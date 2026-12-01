package mars.simulator.pipeline;

import java.awt.BorderLayout;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.Frame;
import java.awt.event.ActionEvent;
import java.io.File;
import java.util.ArrayList;

import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JCheckBox;
import javax.swing.JFileChooser;
import javax.swing.JTextField;
import javax.swing.SwingWorker;
import javax.swing.JProgressBar;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;

import mars.Globals;
import mars.MIPSprogram;
import mars.simulator.pipeline.model.PipelineConfig;
import mars.simulator.pipeline.model.PipelineSchedule;
import mars.simulator.pipeline.model.PredictFirstAnalyzer;
import mars.simulator.pipeline.model.PipelineAttribution;
import mars.simulator.pipeline.model.PipelineDesignSpace;
import mars.simulator.pipeline.model.HazardExplanation;
import java.util.List;

/** Research-grade pipeline analyzer dialog wired to assembly, dynamic trace, and schedule generation. */
public final class ResearchPipelineDialog extends JDialog {
    private final ResearchPipelinePane pane = new ResearchPipelinePane();
    private DynamicTraceRecorder.TraceResult trace;
    private boolean awaitingPrediction;
    private final StudyLogger studyLogger = new StudyLogger();
    private final JCheckBox localLogging = new JCheckBox("Local study logging", false);
    private final JTextField exerciseId = new JTextField("current-program", 14);
    private long predictionStartedNanos;
    private SwingWorker<?, Void> analysisWorker;
    private int analysisGeneration;
    private final JLabel analysisStatus = new JLabel("Ready");
    private final JProgressBar analysisProgress = new JProgressBar();
    private static final int DESIGN_SPACE_LIMIT = 50000;
    private static final class AnalysisResult {
        final DynamicTraceRecorder.TraceResult trace;
        final PipelineSchedule schedule;
        final PipelineAttribution attribution;
        final PipelineDesignSpace designSpace;
        final List<HazardExplanation> explanations;
        AnalysisResult(DynamicTraceRecorder.TraceResult trace, PipelineSchedule schedule,
                       PipelineAttribution attribution, PipelineDesignSpace designSpace,
                       List<HazardExplanation> explanations) {
            this.trace = trace; this.schedule = schedule; this.attribution = attribution;
            this.designSpace = designSpace; this.explanations = explanations;
        }
    }

    public ResearchPipelineDialog(Frame owner) {
        super(owner, "Pipeline Analyzer \u2014 Trace Driven", false);
        init(owner);
    }

    private void init(Frame owner) {
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent event) { invalidateAnalysis(); pane.stopAnimations(); }
            @Override public void windowClosed(WindowEvent event) { invalidateAnalysis(); pane.stopAnimations(); }
        });
        JButton analyze = new JButton("Analyze");
        analyze.addActionListener((ActionEvent event) -> analyzeCurrentProgram());
        JButton reset = new JButton("Reset");
        reset.addActionListener((ActionEvent event) -> { invalidateAnalysis(); trace = null; awaitingPrediction = false; pane.reset(); setBusy(false, "Ready"); });
        JButton close = new JButton("Close");
        close.addActionListener((ActionEvent event) -> setVisible(false));
        JButton export = new JButton("Export study JSONL");
        export.addActionListener((ActionEvent event) -> exportStudyLog());
        JPanel toolbar = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT));
        toolbar.add(analyze); toolbar.add(reset); toolbar.add(close); toolbar.add(export);
        JButton samples = new JButton("Samples");
        JPopupMenu sampleMenu = new JPopupMenu();
        for (PipelineSamples.Sample sample : PipelineSamples.all()) {
            JMenuItem item = new JMenuItem(sample.name);
            item.addActionListener(event -> loadSample(sample));
            sampleMenu.add(item);
        }
        samples.addActionListener(event -> sampleMenu.show(samples, 0, samples.getHeight()));
        toolbar.add(samples);
        toolbar.add(localLogging); toolbar.add(new JLabel("Exercise:")); toolbar.add(exerciseId);
        analysisProgress.setIndeterminate(false); analysisProgress.setPreferredSize(new Dimension(90, 14));
        toolbar.add(analysisProgress); toolbar.add(analysisStatus);
        toolbar.add(new JLabel("Changing configuration re-runs the same recorded trace."));
        pane.setConfigListener(new ResearchPipelinePane.ConfigListener() {
            public void configChanged(PipelineConfig config) {
                if (trace == null) return;
                if (awaitingPrediction) pane.beginPrediction(trace, config); else rebuild(config);
            }
        });
        pane.setLineListener(new ResearchPipelinePane.LineListener() {
            public void lineSelected(int line) {
                if (owner instanceof mars.venus.VenusUI && line > 0) {
                    mars.venus.VenusUI ui = (mars.venus.VenusUI) owner;
                    if (ui.getMainPane() != null && ui.getMainPane().getEditPane() != null)
                        ui.getMainPane().getEditPane().selectLine(line);
                }
            }
        });
        pane.setPredictionListener(new ResearchPipelinePane.PredictionListener() {
            public void submitted(java.util.Map<Integer,Integer> answers, PredictFirstAnalyzer.Diagnosis ignored) {
                if (trace == null) return;
                PredictFirstAnalyzer.Diagnosis diagnosis = PredictFirstAnalyzer.diagnose(
                        trace.entries, pane.getConfig(), answers);
                if (localLogging.isSelected()) {
                    studyLogger.record(exerciseId.getText(), answers, truth(trace, pane.getConfig()),
                            (System.nanoTime() - predictionStartedNanos) / 1000000L, diagnosis, pane.getConfig(),
                            pane.getExplanations());
                }
                awaitingPrediction = false;
                pane.showDiagnosis(diagnosis);
                rebuild(pane.getConfig());
                pane.showDiagnosis(diagnosis);
            }
        });
        getContentPane().setLayout(new BorderLayout(5, 5));
        getContentPane().add(toolbar, BorderLayout.NORTH);
        getContentPane().add(pane, BorderLayout.CENTER);
        setPreferredSize(new Dimension(1280, 720));
        pack();
        setLocationRelativeTo(owner);
    }

    private void analyzeCurrentProgram() {
        try {
            // Assembly remains on the EDT because MARS owns editor and assembler UI state.
            if (getOwner() instanceof mars.venus.VenusUI) {
                mars.venus.VenusUI ui = (mars.venus.VenusUI) getOwner();
                ui.getRunAssembleAction().actionPerformed(new ActionEvent(this, ActionEvent.ACTION_PERFORMED, "pipeline-analyze"));
            }
            MIPSprogram program = Globals.program;
            if (program == null) throw new IllegalStateException("No assembled program is available.");
            startTraceCapture(program, "Recording dynamic instruction trace...");
        } catch (Exception exception) {
            showFailure("Pipeline analysis failed", exception);
        }
    }

    private void loadSample(PipelineSamples.Sample sample) {
        try {
            Globals.program = PipelineSamples.assemble(sample);
            startTraceCapture(Globals.program, "Recording sample trace...");
        } catch (Exception exception) {
            showFailure("Pipeline sample failed", exception);
        }
    }

    /** Captures the trace and performs all expensive analysis away from Swing's event thread. */
    private void startTraceCapture(final MIPSprogram program, String message) {
        invalidateAnalysis();
        final int generation = analysisGeneration;
        setBusy(true, message);
        analysisWorker = new SwingWorker<DynamicTraceRecorder.TraceResult, Void>() {
            @Override protected DynamicTraceRecorder.TraceResult doInBackground() throws Exception {
                DynamicTraceRecorder.TraceResult recorded = new DynamicTraceRecorder().record(program);
                if (recorded.exception != null) throw new IllegalStateException(recorded.exception.getMessage());
                return recorded;
            }
            @Override protected void done() {
                if (generation != analysisGeneration || isCancelled()) return;
                try {
                    trace = get();
                    awaitingPrediction = true;
                    predictionStartedNanos = System.nanoTime();
                    setBusy(false, "Trace ready: " + trace.entries.size() + " instructions");
                    pane.beginPrediction(trace, pane.getConfig());
                } catch (Exception exception) {
                    setBusy(false, "Analysis failed");
                    showFailure("Pipeline analysis failed", exception);
                }
            }
        };
        analysisWorker.execute();
    }

    private AnalysisResult buildAnalysis(DynamicTraceRecorder.TraceResult recorded, PipelineConfig config) {
        PipelineSchedule schedule = PipelineSchedule.build(recorded, config);
        PipelineAttribution attribution = PipelineAttribution.build(recorded, schedule, config,
                recorded.entries.size() <= DESIGN_SPACE_LIMIT);
        PipelineDesignSpace design = recorded.entries.size() <= DESIGN_SPACE_LIMIT
                ? PipelineDesignSpace.compare(recorded, config) : null;
        List<HazardExplanation> explanations = HazardExplainer.explain(recorded, schedule, config);
        return new AnalysisResult(recorded, schedule, attribution, design, explanations);
    }

    private void rebuild(final PipelineConfig config) {
        if (trace == null) return;
        final DynamicTraceRecorder.TraceResult currentTrace = trace;
        invalidateAnalysis();
        final int generation = analysisGeneration;
        setBusy(true, "Recalculating pipeline analysis...");
        analysisWorker = new SwingWorker<AnalysisResult, Void>() {
            @Override protected AnalysisResult doInBackground() { return buildAnalysis(currentTrace, config); }
            @Override protected void done() {
                if (generation != analysisGeneration || isCancelled()) return;
                try {
                    AnalysisResult result = get();
                    pane.loadPrepared(result.trace, result.schedule, result.attribution,
                            result.designSpace, result.explanations);
                    setBusy(false, currentTrace.entries.size() > DESIGN_SPACE_LIMIT
                            ? "Ready (design-space comparison skipped for large trace)" : "Analysis complete");
                } catch (Exception exception) {
                    setBusy(false, "Analysis failed");
                    showFailure("Pipeline analysis failed", exception);
                }
            }
        };
        analysisWorker.execute();
    }

    private void invalidateAnalysis() {
        analysisGeneration++;
        if (analysisWorker != null) analysisWorker.cancel(true);
        analysisWorker = null;
    }

    private void setBusy(boolean busy, String message) {
        analysisProgress.setIndeterminate(busy);
        analysisProgress.setValue(busy ? 0 : 100);
        analysisStatus.setText(message);
    }

    private void showFailure(String title, Exception exception) {
        Throwable cause = exception;
        while (cause.getCause() != null) cause = cause.getCause();
        JOptionPane.showMessageDialog(this, cause.getMessage() == null ? cause.toString() : cause.getMessage(),
                title, JOptionPane.ERROR_MESSAGE);
    }

    private void exportStudyLog() {
        JFileChooser chooser = new JFileChooser();
        chooser.setSelectedFile(new File("pipeline-study.jsonl"));
        if (chooser.showSaveDialog(this) == JFileChooser.APPROVE_OPTION) {
            try {
                if (pane.getExplanations() != null && !pane.getExplanations().isEmpty()) {
                    studyLogger.recordHazards(pane.getExplanations());
                }
                studyLogger.exportTo(chooser.getSelectedFile());
            } catch (Exception exception) {
                JOptionPane.showMessageDialog(this, exception.getMessage(), "Study export failed", JOptionPane.ERROR_MESSAGE);
            }
        }
    }

    private static java.util.Map<Integer,Integer> truth(DynamicTraceRecorder.TraceResult trace,
                                                         PipelineConfig config) {
        PipelineSchedule schedule = PipelineSchedule.build(trace, config);
        java.util.Map<Integer,Integer> result = new java.util.LinkedHashMap<Integer,Integer>();
        for (int i = 0; i < trace.entries.size(); i++) result.put(Integer.valueOf(i), Integer.valueOf(0));
        for (int cycle = 0; cycle < schedule.totalCycles(); cycle++) {
            for (int stage = 0; stage < 5; stage++) {
                PipelineSchedule.Cell cell = schedule.cell(cycle, mars.simulator.pipeline.model.PipelineStage.values()[stage]);
                if (cell.cause != null && cell.consumerIndex >= 0)
                    result.put(Integer.valueOf(cell.consumerIndex), Integer.valueOf(
                            result.get(Integer.valueOf(cell.consumerIndex)).intValue() + 1));
            }
        }
        return result;
    }
}
