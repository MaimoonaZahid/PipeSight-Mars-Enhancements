package mars.simulator.pipeline;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Frame;
import java.awt.event.ActionEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.util.List;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JProgressBar;
import javax.swing.JSeparator;
import javax.swing.JTextField;
import javax.swing.SwingConstants;
import javax.swing.SwingWorker;

import mars.Globals;
import mars.MIPSprogram;
import mars.simulator.pipeline.model.HazardExplanation;
import mars.simulator.pipeline.model.PipelineAttribution;
import mars.simulator.pipeline.model.PipelineConfig;
import mars.simulator.pipeline.model.PipelineDesignSpace;
import mars.simulator.pipeline.model.PipelineSchedule;
import mars.simulator.pipeline.model.PredictFirstAnalyzer;

/** Research-grade pipeline analyzer dialog wired to assembly, dynamic trace, and schedule generation. */
public final class ResearchPipelineDialog extends JDialog {
    private final ResearchPipelinePane pane = new ResearchPipelinePane();
    private DynamicTraceRecorder.TraceResult trace;
    private boolean awaitingPrediction;
    private final StudyLogger studyLogger = new StudyLogger();
    private final JCheckBox localLogging = new JCheckBox("Study log", false);
    private final JTextField exerciseId = new JTextField("current-program", 11);
    private long predictionStartedNanos;
    private SwingWorker<?, Void> analysisWorker;
    private int analysisGeneration;
    private final JLabel analysisStatus = new JLabel("Ready");
    private final JProgressBar analysisProgress = new JProgressBar();

    private final JPanel toolbar = new JPanel(new BorderLayout(8, 0));
    private final JPanel toolbarLeft = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
    private final JPanel toolbarRight = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 4));
    private final JButton analyze = new JButton("Analyze");
    private final JButton samples = new JButton("Samples \u25be");
    private final JButton reset = new JButton("Reset");
    private final JButton inputButton = new JButton("Input\u2026");
    /** Console input fed to read syscalls while recording, one line per read; null = MARS's normal prompts. */
    private String programInput;
    private final JButton export = new JButton("Export JSONL");
    private final JButton close = new JButton("Close");
    private final JLabel exerciseLabel = new JLabel("Exercise:");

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
            @Override public void windowClosing(WindowEvent event) { invalidateAnalysis(); setBusy(false, "Ready"); pane.stopAnimations(); }
            @Override public void windowClosed(WindowEvent event) { invalidateAnalysis(); setBusy(false, "Ready"); pane.stopAnimations(); }
        });

        analyze.setToolTipText("Assemble and trace the current MIPS program");
        analyze.addActionListener((ActionEvent event) -> analyzeCurrentProgram());
        reset.setToolTipText("Clear current trace and analysis");
        reset.addActionListener((ActionEvent event) -> { invalidateAnalysis(); trace = null; awaitingPrediction = false; pane.reset(); setBusy(false, "Ready"); });
        close.addActionListener((ActionEvent event) -> setVisible(false));
        inputButton.setToolTipText("Supply input for programs that read from the console (one line per read). "
                + "Makes the trace reproducible and avoids prompts.");
        inputButton.addActionListener((ActionEvent event) -> editProgramInput());
        export.setToolTipText("Export study log as JSONL");
        export.addActionListener((ActionEvent event) -> exportStudyLog());

        JPopupMenu sampleMenu = new JPopupMenu();
        for (PipelineSamples.Sample sample : PipelineSamples.all()) {
            JMenuItem item = new JMenuItem(sample.name);
            item.addActionListener(event -> loadSample(sample));
            sampleMenu.add(item);
        }
        samples.setToolTipText("Load a built-in teaching sample");
        samples.addActionListener(event -> sampleMenu.show(samples, 0, samples.getHeight()));

        localLogging.setToolTipText("Enable local study logging");
        exerciseId.setToolTipText("Exercise identifier recorded in study logs");
        exerciseId.setPreferredSize(new Dimension(115, 26));

        JSeparator sep = new JSeparator(SwingConstants.VERTICAL);
        sep.setPreferredSize(new Dimension(2, 20));

        toolbarLeft.setOpaque(false);
        toolbarLeft.add(analyze);
        toolbarLeft.add(samples);
        toolbarLeft.add(reset);
        toolbarLeft.add(inputButton);
        toolbarLeft.add(Box.createHorizontalStrut(2));
        toolbarLeft.add(sep);
        toolbarLeft.add(Box.createHorizontalStrut(2));
        toolbarLeft.add(localLogging);
        toolbarLeft.add(exerciseLabel);
        toolbarLeft.add(exerciseId);
        toolbarLeft.add(export);

        analysisProgress.setIndeterminate(false);
        analysisProgress.setPreferredSize(new Dimension(80, 10));
        toolbarRight.setOpaque(false);
        toolbarRight.add(analysisProgress);
        toolbarRight.add(analysisStatus);
        toolbarRight.add(Box.createHorizontalStrut(4));
        toolbarRight.add(close);

        toolbar.add(toolbarLeft, BorderLayout.WEST);
        toolbar.add(toolbarRight, BorderLayout.EAST);

        pane.setThemeListener(this::applyToolbarTheme);
        applyToolbarTheme(pane.getCurrentTheme());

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

        getContentPane().setLayout(new BorderLayout(0, 0));
        getContentPane().add(toolbar, BorderLayout.NORTH);
        getContentPane().add(pane, BorderLayout.CENTER);
        setMinimumSize(new Dimension(960, 620));
        setPreferredSize(new Dimension(1280, 740));
        pack();
        setLocationRelativeTo(owner);
    }

    private void applyToolbarTheme(Theme theme) {
        getContentPane().setBackground(theme.background);
        toolbar.setBackground(theme.surface);
        toolbar.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, theme.border),
                BorderFactory.createEmptyBorder(4, 8, 4, 8)));

        theme.styleButton(analyze, true);
        theme.styleButton(samples, false);
        theme.styleButton(reset, false);
        theme.styleButton(export, false);
        theme.styleButton(close, false);

        localLogging.setBackground(theme.surface);
        localLogging.setForeground(theme.text);
        exerciseLabel.setForeground(theme.mutedText);
        exerciseId.setBackground(theme.surfaceAlt);
        exerciseId.setForeground(theme.text);
        exerciseId.setCaretColor(theme.text);
        exerciseId.setBorder(theme.cardBorder(3, 6, 3, 6));
        analysisStatus.setForeground(theme.mutedText);
        toolbar.repaint();
    }

    /** The program MARS should hold once a recording finishes (recording clears global memory). */
    private MIPSprogram programToRestore;

    /**
     * Recording leaves MARS memory and registers cleared. Put the student's assembled program back
     * so that Run/Step in MARS still executes it after the analyzer has been used.
     */
    private void restoreMarsState() {
        Globals.program = programToRestore;
        if (programToRestore == null || !mars.venus.FileStatus.isAssembled()) return;
        try {
            DynamicTraceRecorder.restoreAssembledState(programToRestore,
                    mars.venus.RunAssembleAction.getMIPSprogramsToAssemble(),
                    mars.venus.RunAssembleAction.getExtendedAssemblerEnabled(),
                    mars.venus.RunAssembleAction.getWarningsAreErrors());
        } catch (mars.ProcessingException e) {
            JOptionPane.showMessageDialog(this, "The analyzer could not restore your assembled program. "
                    + "Please assemble again before running.", "Pipeline Analyzer", JOptionPane.WARNING_MESSAGE);
        }
    }

    private void editProgramInput() {
        javax.swing.JTextArea area = new javax.swing.JTextArea(programInput == null ? "" : programInput, 8, 32);
        area.setToolTipText("One value per line, in the order the program reads them.");
        Object[] message = { "Input for the program's read syscalls (one line per read).\n"
                + "Leave empty to use MARS's normal input prompts.", new javax.swing.JScrollPane(area) };
        int choice = JOptionPane.showConfirmDialog(this, message, "Program input",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (choice != JOptionPane.OK_OPTION) return;
        String text = area.getText();
        programInput = text.trim().isEmpty() ? null : text;
        inputButton.setText(programInput == null ? "Input\u2026" : "Input \u2713");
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
            programToRestore = program;
            startTraceCapture(program, "Recording trace...", programInput);
        } catch (Exception exception) {
            showFailure("Pipeline analysis failed", exception);
        }
    }

    private void loadSample(PipelineSamples.Sample sample) {
        try {
            programToRestore = Globals.program;   // the student's program, not the sample
            Globals.program = PipelineSamples.assemble(sample);
            startTraceCapture(Globals.program, "Recording sample...", null);
        } catch (Exception exception) {
            showFailure("Pipeline sample failed", exception);
        }
    }

    /** Captures the trace and performs all expensive analysis away from Swing's event thread. */
    private void startTraceCapture(final MIPSprogram program, String message, final String scriptedInput) {
        invalidateAnalysis();
        final int generation = analysisGeneration;
        setBusy(true, message);
        analysisWorker = new SwingWorker<DynamicTraceRecorder.TraceResult, Void>() {
            @Override protected DynamicTraceRecorder.TraceResult doInBackground() throws Exception {
                DynamicTraceRecorder.TraceResult recorded = new DynamicTraceRecorder().record(program, scriptedInput);
                if (recorded.exception != null) throw new IllegalStateException(recorded.incompleteReason());
                return recorded;
            }
            @Override protected void done() {
                restoreMarsState();
                if (generation != analysisGeneration || isCancelled()) return;
                try {
                    trace = get();
                    awaitingPrediction = true;
                    predictionStartedNanos = System.nanoTime();
                    setBusy(false, "Trace ready (" + trace.entries.size() + ")");
                    pane.beginPrediction(trace, pane.getConfig());
                } catch (Exception exception) {
                    setBusy(false, "Failed");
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
        setBusy(true, "Analyzing...");
        analysisWorker = new SwingWorker<AnalysisResult, Void>() {
            @Override protected AnalysisResult doInBackground() { return buildAnalysis(currentTrace, config); }
            @Override protected void done() {
                if (generation != analysisGeneration || isCancelled()) return;
                try {
                    AnalysisResult result = get();
                    pane.loadPrepared(result.trace, result.schedule, result.attribution,
                            result.designSpace, result.explanations);
                    setBusy(false, currentTrace.entries.size() > DESIGN_SPACE_LIMIT
                            ? "Complete (large trace)" : "Complete");
                } catch (Exception exception) {
                    setBusy(false, "Failed");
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
        // While a trace is being recorded or an analysis rebuilt, starting another one would race with it
        // (MARS memory and registers are global), so the starters are disabled until it is ready. Reset stays
        // enabled and cancels.
        analyze.setEnabled(!busy);
        samples.setEnabled(!busy);
        inputButton.setEnabled(!busy);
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
