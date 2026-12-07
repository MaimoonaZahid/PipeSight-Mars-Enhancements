package mars.simulator.pipeline;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.RoundRectangle2D;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.event.ChangeEvent;
import javax.swing.event.ChangeListener;
import javax.swing.event.ListSelectionEvent;
import javax.swing.event.TableColumnModelEvent;
import javax.swing.event.TableColumnModelListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;

import mars.simulator.pipeline.model.HazardExplainer;
import mars.simulator.pipeline.model.HazardExplanation;
import mars.simulator.pipeline.model.PipelineAttribution;
import mars.simulator.pipeline.model.CacheConfig;
import mars.simulator.pipeline.model.ExecuteLatencies;
import mars.simulator.pipeline.model.PipelineConfig;
import mars.simulator.pipeline.model.PipelineDesignSpace;
import mars.simulator.pipeline.model.PipelineSchedule;
import mars.simulator.pipeline.model.PredictFirstAnalyzer;
import mars.simulator.pipeline.model.StallCause;

/** Research pipeline view: configuration, virtualized diagram window, and statistics. */
public final class ResearchPipelinePane extends JPanel {
    public interface ConfigListener { void configChanged(PipelineConfig config); }
    public interface LineListener { void lineSelected(int line); }
    public interface PredictionListener { void submitted(Map<Integer,Integer> answers, PredictFirstAnalyzer.Diagnosis diagnosis); }
    public interface ThemeListener { void themeChanged(Theme theme); }

    private static final String IDLE_SUMMARY = "Ready \u2014 click Analyze or pick a Sample.";

    private final JComboBox<PipelineConfig.ForwardingMode> forwarding = new JComboBox<PipelineConfig.ForwardingMode>(PipelineConfig.ForwardingMode.values());
    private final JCheckBox firstHalf = new JCheckBox("WB first half-cycle", true);
    private final JComboBox<PipelineConfig.BranchResolutionStage> branchStage = new JComboBox<PipelineConfig.BranchResolutionStage>(PipelineConfig.BranchResolutionStage.values());
    private final JComboBox<PipelineConfig.BranchPolicy> branchPolicy = new JComboBox<PipelineConfig.BranchPolicy>(PipelineConfig.BranchPolicy.values());
    private final JCheckBox delaySlot = new JCheckBox("Delay slot", false);
    private final JCheckBox darkTheme = new JCheckBox("Dark theme", false);
    private final JSpinner predictorSize = new JSpinner(new javax.swing.SpinnerNumberModel(64, 1, 4096, 1));
    // Optional timing realism. Index 0 of each is "off", which reproduces the classic ideal pipeline exactly.
    private static final String[] EXECUTE_CHOICES = {"1 cycle (ideal)", "Multi-cycle (holds pipeline)", "Overlapped units"};
    private static final String[] CACHE_CHOICES = {"Off (perfect)", "64 B direct", "256 B 2-way", "1 KB 4-way", "256 B 2-way + write buffer",
        "256 B 2-way write-back", "256 B 2-way + prefetch", "64 B direct + wrong-path"};
    private final JCheckBox unifiedMemory = new JCheckBox("Shared memory port");
    private final JCheckBox slowSyscalls = new JCheckBox("Slow syscalls (20 cycles)");
    private final JCheckBox syscallTrap = new JCheckBox("Syscall is a trap (flush)");
    private final JCheckBox earlyOut = new JCheckBox("Early-out mul/div");
    private static final String[] TLB_CHOICES = {"Off", "4 entries, 4 KB pages (+20)"};
    private final JComboBox<String> tlbBox = new JComboBox<String>(TLB_CHOICES);
    private static final String[] L2_CHOICES = {"Off (memory)", "2 KB 4-way (+30)"};
    private final JComboBox<String> secondLevelCache = new JComboBox<String>(L2_CHOICES);
    private final JComboBox<String> executeUnits = new JComboBox<String>(EXECUTE_CHOICES);
    private final JComboBox<String> instructionCache = new JComboBox<String>(CACHE_CHOICES);
    private final JComboBox<String> dataCache = new JComboBox<String>(CACHE_CHOICES);
    private final PipelineDiagramPanel diagram = new PipelineDiagramPanel();

    private final JLabel cyclesValue = new JLabel("\u2014");
    private final JLabel cpiValue = new JLabel("\u2014");
    private final List<JLabel> mutedLabels = new ArrayList<JLabel>();
    private final JPanel hazardChipsPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
    private final CpiStackPanel cpiStack = new CpiStackPanel();
    private final JPanel statsCard = new JPanel(new BorderLayout(12, 6));
    private final JPanel configCard = new JPanel(new BorderLayout(0, 8));
    private final JPanel summaryCard = new JPanel(new BorderLayout());
    private final JPanel diagnosisBar = new JPanel(new BorderLayout(8, 0));
    private final JLabel diagnosisLabel = new JLabel("");
    private final JLabel summaryLabel = new JLabel(IDLE_SUMMARY);
    private final JTabbedPane tabs = new JTabbedPane();

    private final List<HazardExplanation> explanations = new ArrayList<HazardExplanation>();
    private final ExplanationTableModel explanationModel = new ExplanationTableModel();
    private final JTable explanationTable = new JTable(explanationModel) {
        @Override
        public String getToolTipText(MouseEvent event) {
            int row = rowAtPoint(event.getPoint());
            int col = columnAtPoint(event.getPoint());
            if (row < 0 || col < 0) return null;
            int modelRow = convertRowIndexToModel(row);
            int modelCol = convertColumnIndexToModel(col);
            if (modelRow < 0 || modelRow >= explanations.size()) return null;
            HazardExplanation exp = explanations.get(modelRow);
            switch (modelCol) {
                case 0:
                    return exp.cycle > 0 ? "Stall/flush at Cycle " + exp.cycle : null;
                case 1:
                    return "<html><b>" + Theme.causeShortName(exp.hazardType) + "</b>: " + escapeHtml(exp.summary) + "</html>";
                case 2:
                    return exp.flushedCycles > 0
                            ? exp.flushedCycles + (exp.flushedCycles == 1 ? " cycle flushed" : " cycles flushed")
                            : exp.stallCycles + (exp.stallCycles == 1 ? " cycle stalled" : " cycles stalled");
                case 3:
                    return exp.consumerInstruction != null
                            ? "<html><b>Consumer:</b> " + escapeHtml(exp.consumerInstruction) + "</html>" : null;
                case 4:
                    return exp.producerInstruction != null
                            ? "<html><b>Producer:</b> " + escapeHtml(exp.producerInstruction) + "</html>" : null;
                case 5:
                    return exp.register != null ? "Conflict register: " + exp.register : null;
                case 6:
                    if (hideExplanations.isSelected()) return "Quiz mode is active \u2014 uncheck 'Quiz mode' to reveal.";
                    return "<html><body style='width: 380px; font-family: sans-serif; font-size: 11px;'>"
                            + "<b>Summary:</b> " + escapeHtml(exp.summary) + "</body></html>";
                case 7:
                    if (hideExplanations.isSelected()) return "Quiz mode is active.";
                    return "<html><body style='width: 320px; font-family: sans-serif; font-size: 11px;'>"
                            + "<b>Optimization tip:</b> " + escapeHtml(exp.fixHint) + "</body></html>";
                default:
                    return super.getToolTipText(event);
            }
        }
    };
    private final JCheckBox hideExplanations = new JCheckBox("Quiz mode (hide explanations)", false);
    private final JLabel explanationBanner = new JLabel("No analysis yet.");
    private final JTextArea detailArea = new JTextArea(4, 50);
    private final JLabel detailTitle = new JLabel("Select a hazard to view details");
    private final JLabel detailStages = new JLabel(" ");
    private final JLabel detailHint = new JLabel(" ");
    private final JPanel detailCard = new JPanel(new BorderLayout(6, 6));

    private final JTable attributionTable = new JTable(new AttributionTableModel());
    private final JTable eventTable = new JTable(new EventTableModel()) {
        @Override
        public String getToolTipText(MouseEvent event) {
            int row = rowAtPoint(event.getPoint());
            int col = columnAtPoint(event.getPoint());
            if (row < 0 || col < 0) return null;
            Object val = getValueAt(row, col);
            if (val == null) return null;
            String text = val.toString().trim();
            if (text.isEmpty() || text.equals("\u2014")) return null;
            if (text.length() > 30) {
                return "<html><body style='width: 340px; font-family: sans-serif; font-size: 11px;'>"
                        + escapeHtml(text) + "</body></html>";
            }
            return text;
        }
    };
    private final JTable designTable = new JTable(new DesignTableModel());
    private final JButton exportDesignBtn = new JButton("Export CSV");
    private final JButton submitPredictionBtn = new JButton("Submit predictions");

    private final CardLayout centerLayout = new CardLayout();
    private final JPanel center = new JPanel(centerLayout);
    private final PredictionTableModel predictionModel = new PredictionTableModel();
    private final JTable predictionTable = new JTable(predictionModel);

    private PipelineAttribution attribution;
    private PipelineDesignSpace designSpace;
    private ConfigListener listener;
    private LineListener lineListener;
    private PredictionListener predictionListener;
    private ThemeListener themeListener;
    private Theme currentTheme = Theme.light();

    public ResearchPipelinePane() {
        super(new BorderLayout(10, 8));
        forwarding.setSelectedItem(PipelineConfig.ForwardingMode.FULL);
        branchStage.setSelectedItem(PipelineConfig.BranchResolutionStage.EX);
        branchPolicy.setSelectedItem(PipelineConfig.BranchPolicy.STALL);
        setControlHeight(forwarding, 28);
        setControlHeight(branchStage, 28);
        setControlHeight(branchPolicy, 28);
        setControlHeight(predictorSize, 26);
        setControlHeight(executeUnits, 28);
        setControlHeight(instructionCache, 28);
        setControlHeight(dataCache, 28);
        setControlHeight(secondLevelCache, 28);
        setControlHeight(tlbBox, 28);

        setBorder(BorderFactory.createEmptyBorder(8, 12, 10, 12));

        summaryLabel.setFont(summaryLabel.getFont().deriveFont(Font.BOLD, 12.5f));
        summaryCard.add(summaryLabel, BorderLayout.CENTER);
        add(summaryCard, BorderLayout.NORTH);

        add(configPanel(), BorderLayout.WEST);

        tabs.addTab("Pipeline diagram", diagram);
        tabs.addTab("Source attribution", attributionPanel());
        tabs.addTab("Design space", designPanel());
        tabs.addTab("Why? Explanations", explanationsPanel());
        tabs.addChangeListener(event -> updateTabColors());
        center.add(tabs, "analysis");
        center.add(predictionPanel(), "prediction");
        add(center, BorderLayout.CENTER);

        add(statsPanel(), BorderLayout.SOUTH);

        ActionListener changed = new ActionListener() { public void actionPerformed(ActionEvent event) { notifyConfigChanged(); } };
        forwarding.addActionListener(changed);
        branchStage.addActionListener(changed);
        branchPolicy.addActionListener(changed);
        delaySlot.addActionListener(changed);
        firstHalf.addActionListener(changed);
        predictorSize.addChangeListener(new ChangeListener() { public void stateChanged(ChangeEvent event) { notifyConfigChanged(); } });
        executeUnits.addActionListener(changed);
        unifiedMemory.addActionListener(changed);
        slowSyscalls.addActionListener(changed);
        syscallTrap.addActionListener(changed);
        earlyOut.addActionListener(changed);
        tlbBox.addActionListener(changed);
        secondLevelCache.addActionListener(changed);
        instructionCache.addActionListener(changed);
        dataCache.addActionListener(changed);

        forwarding.setToolTipText("Choose which results can be forwarded to dependent instructions.");
        firstHalf.setToolTipText("When enabled, a register written in WB can be read in ID during the same cycle.");
        branchStage.setToolTipText("Select the pipeline stage where a branch decision is resolved.");
        branchPolicy.setToolTipText("Choose how control hazards are handled.");
        predictorSize.setToolTipText("Number of entries in the branch-predictor table.");
        delaySlot.setToolTipText("Model the architectural MIPS branch delay slot.");
        executeUnits.setToolTipText("mul 4, div 10, FP add 2, FP mul 4, FP div/sqrt 12 cycles. Multi-cycle holds the whole pipeline; "
                + "Overlapped runs them in separate units (only dependent or conflicting instructions wait).");
        syscallTrap.setToolTipText("Each syscall flushes younger instructions like a trap into the operating system (charged as an exception).");
        earlyOut.setToolTipText("Integer multiply/divide finish sooner for small operands (the configured latency is the worst case).");
        tlbBox.setToolTipText("Unified TLB translating every fetch and data access; a miss costs a 20-cycle page-table walk.");
        slowSyscalls.setToolTipText("Each syscall (I/O, system service) holds the pipeline for 20 cycles.");
        secondLevelCache.setToolTipText("Unified L2 behind both L1 caches: an L1 miss that hits in L2 costs the L1 penalty; one that also "
                + "misses in L2 adds 30 cycles for memory.");
        unifiedMemory.setToolTipText("One memory port shared by instruction fetch and loads/stores: IF stalls while a load/store is in MEM "
                + "(applies to whichever side has no cache).");
        instructionCache.setToolTipText("Instruction cache (16-byte lines, LRU, 10-cycle miss). A miss delays fetch.");
        dataCache.setToolTipText("Data cache (16-byte lines, LRU, write-allocate, 10-cycle miss). A miss holds the pipeline in MEM.");
        darkTheme.setToolTipText("Switch between light and dark themes.");

        applyTheme(false);
    }

    public void setConfigListener(ConfigListener listener) { this.listener = listener; }
    public void setLineListener(LineListener listener) { this.lineListener = listener; }
    public void setPredictionListener(PredictionListener listener) { this.predictionListener = listener; }
    public void setThemeListener(ThemeListener listener) { this.themeListener = listener; }
    public Theme getCurrentTheme() { return currentTheme; }

    public PipelineConfig getConfig() {
        return new PipelineConfig((PipelineConfig.ForwardingMode) forwarding.getSelectedItem(), firstHalf.isSelected(),
                (PipelineConfig.BranchResolutionStage) branchStage.getSelectedItem(),
                (PipelineConfig.BranchPolicy) branchPolicy.getSelectedItem(), delaySlot.isSelected(),
                ((Integer) predictorSize.getValue()).intValue(),
                executeLatencies(), cachePreset(instructionCache.getSelectedIndex()), cachePreset(dataCache.getSelectedIndex()),
                unifiedMemory.isSelected(),
                secondLevelCache.getSelectedIndex() == 1 ? new CacheConfig(2048, 16, 4, 30) : null,
                tlbBox.getSelectedIndex() == 1 ? new CacheConfig(4 * 4096, 4096, 4, 20) : null);
    }

    private ExecuteLatencies executeLatencies() {
        ExecuteLatencies latencies = executeUnits.getSelectedIndex() == 1 ? ExecuteLatencies.textbook()
                : executeUnits.getSelectedIndex() == 2 ? ExecuteLatencies.textbookOverlapped() : ExecuteLatencies.unit();
        if (slowSyscalls.isSelected()) latencies = latencies.withSyscall(20);
        if (syscallTrap.isSelected()) latencies = latencies.withSyscallTrap(true);
        if (earlyOut.isSelected()) latencies = latencies.withEarlyOut(true);
        return latencies;
    }

    /** Presets for the cache selectors: 0 = off (perfect memory). All use 16-byte lines and a 10-cycle miss. */
    private static CacheConfig cachePreset(int index) {
        switch (index) {
            case 1: return new CacheConfig(64, 16, 1, 10);
            case 2: return new CacheConfig(256, 16, 2, 10);
            case 3: return new CacheConfig(1024, 16, 4, 10);
            case 4: return new CacheConfig(256, 16, 2, 10, true);
            case 5: return new CacheConfig(256, 16, 2, 10).withWriteBack(10);          // dirty evictions cost 10 more (data side)
            case 6: return new CacheConfig(256, 16, 2, 10).withPrefetch(true);         // next-line prefetch on a miss
            case 7: return new CacheConfig(64, 16, 1, 10).withWrongPathFetches(true);  // wrong-path fetches touch it (I-cache)
            default: return null;
        }
    }

    public List<HazardExplanation> getExplanations() { return Collections.unmodifiableList(explanations); }

    /** Legacy synchronous entry point retained for tests and small embedded callers. */
    public void load(DynamicTraceRecorder.TraceResult trace, PipelineSchedule schedule) {
        PipelineConfig config = getConfig();
        PipelineAttribution computedAttribution = schedule == null ? null
                : PipelineAttribution.build(trace, schedule, config, trace.entries.size() <= 50000);
        PipelineDesignSpace computedDesign = schedule == null || trace.entries.size() > 50000
                ? null : PipelineDesignSpace.compare(trace, config);
        List<HazardExplanation> computedExplanations = schedule == null ? Collections.<HazardExplanation>emptyList()
                : HazardExplainer.explain(trace, schedule, config);
        loadPrepared(trace, schedule, computedAttribution, computedDesign, computedExplanations);
    }

    /** Installs analysis results already computed by a background worker. Must be called on the EDT. */
    public void loadPrepared(DynamicTraceRecorder.TraceResult trace, PipelineSchedule schedule,
                             PipelineAttribution computedAttribution, PipelineDesignSpace computedDesign,
                             List<HazardExplanation> computedExplanations) {
        centerLayout.show(center, "analysis");
        diagram.setData(trace, schedule);
        summaryLabel.setText(formatSummary(trace, schedule));
        summaryLabel.setToolTipText(PipelineStory.summary(trace, schedule));
        attribution = computedAttribution;
        designSpace = computedDesign;
        explanations.clear();
        if (computedExplanations != null) explanations.addAll(computedExplanations);
        ((AttributionTableModel) attributionTable.getModel()).fireTableDataChanged();
        ((EventTableModel) eventTable.getModel()).fireTableDataChanged();
        ((DesignTableModel) designTable.getModel()).fireTableDataChanged();
        explanationModel.fireTableDataChanged();

        if (explanations.isEmpty()) {
            explanationBanner.setText(schedule == null ? "No analysis yet." : "No hazards detected \u2014 0 stalls or flushes.");
            explanationBanner.setForeground(schedule == null ? currentTheme.mutedText : new Color(22, 163, 74));
            updateDetailSelection();
        } else {
            explanationBanner.setText(explanations.size() + (explanations.size() == 1 ? " hazard" : " hazards"));
            explanationBanner.setForeground(currentTheme.text);
            explanationTable.getSelectionModel().setSelectionInterval(0, 0);
            updateRowHeights();
        }

        if (schedule == null) {
            cyclesValue.setText("\u2014");
            cpiValue.setText("\u2014");
            updateHazardChips(null);
            cpiStack.setStatistics(null);
            return;
        }
        cyclesValue.setText(String.valueOf(schedule.statistics().totalCycles));
        cpiValue.setText(String.format("%.3f", schedule.statistics().cpi));
        updateHazardChips(schedule);
        cpiStack.setStatistics(schedule);
    }

    public void reset() {
        diagram.reset();
        cyclesValue.setText("\u2014");
        cpiValue.setText("\u2014");
        updateHazardChips(null);
        cpiStack.setStatistics(null);
        summaryLabel.setText(IDLE_SUMMARY);
        summaryLabel.setToolTipText(null);
        diagnosisLabel.setText("");
        diagnosisBar.setVisible(false);
        explanations.clear();
        explanationModel.fireTableDataChanged();
        explanationBanner.setText("No analysis yet.");
        explanationBanner.setForeground(currentTheme.mutedText);
        updateDetailSelection();
        revalidate();
        repaint();
    }

    public void stopAnimations() { diagram.stopAnimations(); }

    /** Shows predictions before the generated schedule is made visible. */
    public void beginPrediction(DynamicTraceRecorder.TraceResult trace, PipelineConfig config) {
        predictionModel.setTrace(trace);
        diagnosisLabel.setText("");
        diagnosisBar.setVisible(false);
        centerLayout.show(center, "prediction");
    }

    public void showDiagnosis(PredictFirstAnalyzer.Diagnosis diagnosis) {
        if (diagnosis == null) {
            diagnosisLabel.setText("");
            diagnosisBar.setVisible(false);
            return;
        }
        String score = diagnosis.bestAgreement + "/" + diagnosis.comparedAnswers + " correct";
        String shortText;
        if (diagnosis.bestMatches.isEmpty()) {
            shortText = "Prediction: " + score + " \u2014 " + diagnosis.feedback;
        } else if (diagnosis.bestMatches.size() == 1) {
            shortText = "Prediction (" + score + "): " + formatMutant(diagnosis.bestMatches.get(0))
                    + " \u2014 " + diagnosis.followUpExercise;
        } else {
            shortText = "Prediction (" + score + "): Matches " + formatMutants(diagnosis.bestMatches)
                    + " \u2014 try a separating sample";
        }
        diagnosisLabel.setText(shortText);
        diagnosisLabel.setToolTipText("<html><body style='width: 440px'>"
                + "<b>Score:</b> " + score + "<br>"
                + "<b>Feedback:</b> " + escapeHtml(diagnosis.feedback) + "<br>"
                + "<b>Next step:</b> " + escapeHtml(diagnosis.followUpExercise) + "</body></html>");
        diagnosisBar.setVisible(true);
        statsCard.revalidate();
    }

    private static String formatMutant(PredictFirstAnalyzer.Mutant m) {
        return m.name().toLowerCase().replace('_', ' ');
    }

    private static String formatMutants(List<PredictFirstAnalyzer.Mutant> list) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(formatMutant(list.get(i)));
        }
        return sb.toString();
    }

    private String formatSummary(DynamicTraceRecorder.TraceResult trace, PipelineSchedule schedule) {
        if (trace == null || schedule == null) return IDLE_SUMMARY;
        StringBuilder sb = new StringBuilder(PipelineStory.incompleteBanner(trace));
        sb.append(trace.entries.size()).append(" instructions")
                .append("  \u00b7  ").append(schedule.totalCycles()).append(" cycles")
                .append("  \u00b7  CPI ").append(String.format("%.3f", schedule.statistics().cpi));
        PipelineSchedule.CacheStats icacheStats = schedule.instructionCacheStats();
        PipelineSchedule.CacheStats dcacheStats = schedule.dataCacheStats();
        if (icacheStats != null) sb.append("  \u00b7  I$ ").append(icacheStats.misses).append('/').append(icacheStats.accesses()).append(" miss");
        if (dcacheStats != null) sb.append("  \u00b7  D$ ").append(dcacheStats.misses).append('/').append(dcacheStats.accesses()).append(" miss");
        PipelineSchedule.CacheStats l2Stats = schedule.secondLevelCacheStats();
        PipelineSchedule.CacheStats tlbStats = schedule.tlbStats();
        if (tlbStats != null) sb.append("  \u00b7  TLB ").append(tlbStats.misses).append('/').append(tlbStats.accesses()).append(" miss");
        if (l2Stats != null) sb.append("  \u00b7  L2 ").append(l2Stats.misses).append('/').append(l2Stats.accesses()).append(" miss");
        int totalLost = 0;
        for (StallCause cause : StallCause.values()) {
            int count = schedule.statistics().cyclesLostByCause.get(cause).intValue();
            totalLost += count;
            if (count > 0) {
                sb.append("  \u00b7  ").append(count).append(' ').append(Theme.causeShortName(cause));
            }
        }
        if (totalLost == 0) {
            sb.append("  \u00b7  No hazards");
        } else {
            String full = PipelineStory.summary(trace, schedule);
            int idx = full.indexOf("Biggest offender: line ");
            if (idx >= 0) {
                String tail = full.substring(idx + "Biggest offender: line ".length()).replace(".", "").trim();
                sb.append("  \u00b7  Top line: ").append(tail);
            }
        }
        return sb.toString();
    }

    private JPanel predictionPanel() {
        JPanel panel = new JPanel(new BorderLayout(0, 8));
        panel.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        JLabel header = new JLabel("Predict stall cycles per instruction before viewing the schedule");
        header.setFont(header.getFont().deriveFont(Font.BOLD, 12.5f));
        header.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));
        panel.add(header, BorderLayout.NORTH);

        styleTable(predictionTable);
        predictionTable.setFillsViewportHeight(true);
        panel.add(new JScrollPane(predictionTable), BorderLayout.CENTER);

        submitPredictionBtn.addActionListener(event -> {
            if (predictionListener != null) predictionListener.submitted(predictionModel.answers(), null);
        });
        JPanel bottom = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 2));
        bottom.setOpaque(false);
        bottom.add(submitPredictionBtn);
        panel.add(bottom, BorderLayout.SOUTH);
        return panel;
    }

    private JPanel attributionPanel() {
        styleTable(attributionTable);
        attributionTable.setAutoCreateRowSorter(true);
        attributionTable.addMouseListener(new MouseAdapter() {
            public void mouseClicked(MouseEvent event) {
                int row = attributionTable.rowAtPoint(event.getPoint());
                if (row >= 0 && lineListener != null && attribution != null) {
                    int modelRow = attributionTable.convertRowIndexToModel(row);
                    lineListener.lineSelected(attribution.lines.get(modelRow).sourceLine);
                }
            }
        });
        attributionTable.setToolTipText("Click a row to select that source line in the editor.");

        styleTable(eventTable);
        eventTable.setAutoCreateRowSorter(true);
        eventTable.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        int[] evWidths = {120, 100, 100, 72, 136, 480};
        for (int i = 0; i < evWidths.length && i < eventTable.getColumnCount(); i++) {
            TableColumn col = eventTable.getColumnModel().getColumn(i);
            col.setPreferredWidth(evWidths[i]);
            col.setWidth(evWidths[i]);
            col.setMinWidth(evWidths[i] / 2);
        }
        eventTable.addMouseListener(new MouseAdapter() {
            public void mouseClicked(MouseEvent event) {
                int row = eventTable.rowAtPoint(event.getPoint());
                if (row >= 0 && attribution != null) {
                    int modelRow = eventTable.convertRowIndexToModel(row);
                    PipelineAttribution.StallEvent stall = attribution.events.get(modelRow);
                    if (lineListener != null && stall.consumerLine > 0) {
                        lineListener.lineSelected(stall.consumerLine);
                    }
                    for (int i = 0; i < explanations.size(); i++) {
                        HazardExplanation exp = explanations.get(i);
                        if (exp.hazardType == stall.cause && exp.consumerLine == stall.consumerLine) {
                            explanationTable.getSelectionModel().setSelectionInterval(i, i);
                            break;
                        }
                    }
                }
            }
        });

        JPanel topPane = new JPanel(new BorderLayout(0, 4));
        topPane.add(sectionTitle("By source line"), BorderLayout.NORTH);
        topPane.add(new JScrollPane(attributionTable), BorderLayout.CENTER);

        JPanel bottomPane = new JPanel(new BorderLayout(0, 4));
        bottomPane.add(sectionTitle("Stall events"), BorderLayout.NORTH);
        bottomPane.add(new JScrollPane(eventTable), BorderLayout.CENTER);

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, topPane, bottomPane);
        split.setResizeWeight(0.52);
        split.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(split, BorderLayout.CENTER);
        return panel;
    }

    private JPanel explanationsPanel() {
        JPanel panel = new JPanel(new BorderLayout(0, 8));
        panel.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));

        JPanel top = new JPanel(new BorderLayout(12, 0));
        top.setOpaque(false);
        explanationBanner.setFont(explanationBanner.getFont().deriveFont(Font.BOLD, 12f));
        top.add(explanationBanner, BorderLayout.WEST);
        top.add(hideExplanations, BorderLayout.EAST);
        panel.add(top, BorderLayout.NORTH);

        hideExplanations.addActionListener(event -> {
            explanationModel.fireTableDataChanged();
            updateDetailSelection();
            updateRowHeights();
        });

        styleTable(explanationTable);
        explanationTable.setAutoCreateRowSorter(true);
        explanationTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        explanationTable.setRowHeight(52);
        explanationTable.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);

        int[] prefWidths = {52, 115, 88, 210, 195, 65, 520, 480};
        int[] minWidths  = {45, 95, 78, 160, 150, 50, 280, 240};
        for (int i = 0; i < prefWidths.length && i < explanationTable.getColumnCount(); i++) {
            TableColumn col = explanationTable.getColumnModel().getColumn(i);
            col.setPreferredWidth(prefWidths[i]);
            col.setWidth(prefWidths[i]);
            col.setMinWidth(minWidths[i]);
        }
        explanationTable.getColumnModel().getColumn(0).setMaxWidth(65);
        explanationTable.getColumnModel().getColumn(5).setMaxWidth(80);

        DefaultTableCellRenderer centerRenderer = new DefaultTableCellRenderer();
        centerRenderer.setHorizontalAlignment(SwingConstants.CENTER);
        explanationTable.getColumnModel().getColumn(0).setCellRenderer(centerRenderer);
        explanationTable.getColumnModel().getColumn(2).setCellRenderer(centerRenderer);
        explanationTable.getColumnModel().getColumn(5).setCellRenderer(centerRenderer);

        MultiLineCellRenderer multiLineRenderer = new MultiLineCellRenderer();
        explanationTable.getColumnModel().getColumn(6).setCellRenderer(multiLineRenderer);
        explanationTable.getColumnModel().getColumn(7).setCellRenderer(multiLineRenderer);

        explanationTable.getColumnModel().addColumnModelListener(new TableColumnModelListener() {
            public void columnAdded(TableColumnModelEvent e) { }
            public void columnRemoved(TableColumnModelEvent e) { }
            public void columnMoved(TableColumnModelEvent e) { }
            public void columnMarginChanged(ChangeEvent e) { updateRowHeights(); }
            public void columnSelectionChanged(ListSelectionEvent e) { }
        });

        explanationTable.getColumnModel().getColumn(1).setCellRenderer(new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable table, Object value,
                    boolean isSelected, boolean hasFocus, int row, int column) {
                Component c = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
                if (value instanceof StallCause) {
                    StallCause cause = (StallCause) value;
                    setText(Theme.causeShortName(cause));
                    setHorizontalAlignment(SwingConstants.CENTER);
                    setFont(getFont().deriveFont(Font.BOLD));
                    if (!isSelected) {
                        setBackground(currentTheme.causeTint(cause));
                        setForeground(currentTheme.cause(cause));
                    }
                }
                return c;
            }
        });

        explanationTable.getSelectionModel().addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting()) {
                updateDetailSelection();
            }
        });

        detailTitle.setFont(detailTitle.getFont().deriveFont(Font.BOLD, 12.5f));
        detailCard.add(detailTitle, BorderLayout.NORTH);

        detailArea.setEditable(false);
        detailArea.setLineWrap(true);
        detailArea.setWrapStyleWord(true);
        detailArea.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
        JScrollPane detailScroll = new JScrollPane(detailArea);
        detailScroll.setBorder(null);
        detailCard.add(detailScroll, BorderLayout.CENTER);

        JPanel bottomInfo = new JPanel(new GridLayout(2, 1, 4, 4));
        bottomInfo.setOpaque(false);
        bottomInfo.add(detailStages);
        bottomInfo.add(detailHint);
        detailCard.add(bottomInfo, BorderLayout.SOUTH);

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT,
                new JScrollPane(explanationTable), detailCard);
        split.setResizeWeight(0.64);
        panel.add(split, BorderLayout.CENTER);
        return panel;
    }

    private void updateDetailSelection() {
        int selected = explanationTable.getSelectedRow();
        if (selected < 0 || selected >= explanations.size()) {
            detailTitle.setText("Select a hazard to view details");
            detailArea.setText("");
            detailStages.setText(" ");
            detailHint.setText(" ");
            return;
        }
        int modelRow = explanationTable.convertRowIndexToModel(selected);
        HazardExplanation exp = explanations.get(modelRow);

        if (exp.cycle > 0) {
            diagram.setCycle(exp.cycle - 1);
        }
        if (lineListener != null && exp.consumerLine > 0) {
            lineListener.lineSelected(exp.consumerLine);
        }

        if (hideExplanations.isSelected()) {
            detailTitle.setText(Theme.causeShortName(exp.hazardType) + " (Quiz mode)");
            detailArea.setText("Explanation hidden in quiz mode. Uncheck 'Quiz mode' to reveal details and fix hints.");
            detailStages.setText("Data flow: [Hidden]");
            detailHint.setText("Fix hint: [Hidden]");
        } else {
            detailTitle.setText("<html><b>" + Theme.causeShortName(exp.hazardType) + ":</b> " + escapeHtml(exp.summary) + "</html>");
            detailArea.setText(exp.detail);
            detailStages.setText("<html><b>Data flow:</b> " + (exp.producerReadyStage != null ? exp.producerReadyStage : "\u2014")
                    + " \u2192 " + (exp.consumerNeedStage != null ? exp.consumerNeedStage : "\u2014") + "</html>");
            detailHint.setText("<html><b>Tip:</b> " + escapeHtml(exp.fixHint) + "</html>");
        }
    }

    private JPanel designPanel() {
        JPanel panel = new JPanel(new BorderLayout(0, 6));
        panel.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        styleTable(designTable);
        designTable.setAutoCreateRowSorter(true);
        panel.add(new JScrollPane(designTable), BorderLayout.CENTER);

        exportDesignBtn.addActionListener(event -> exportDesignCsv());
        JPanel footer = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 2));
        footer.setOpaque(false);
        footer.add(exportDesignBtn);
        panel.add(footer, BorderLayout.SOUTH);
        return panel;
    }

    private void exportDesignCsv() {
        if (designSpace == null) return;
        JFileChooser chooser = new JFileChooser();
        chooser.setSelectedFile(new File("pipeline-design-space.csv"));
        if (chooser.showSaveDialog(this) == JFileChooser.APPROVE_OPTION) {
            try { designSpace.writeCsv(chooser.getSelectedFile()); }
            catch (IOException exception) { javax.swing.JOptionPane.showMessageDialog(this, exception.getMessage(), "CSV export failed", javax.swing.JOptionPane.ERROR_MESSAGE); }
        }
    }

    private void notifyConfigChanged() { if (listener != null) listener.configChanged(getConfig()); }

    private JPanel configPanel() {
        configCard.setPreferredSize(new Dimension(226, 840));

        JLabel title = new JLabel("Configuration");
        title.setFont(title.getFont().deriveFont(Font.BOLD, 13f));
        title.setToolTipText("Changing configuration re-runs the same recorded trace.");
        configCard.add(title, BorderLayout.NORTH);

        JPanel form = new JPanel(new GridBagLayout());
        form.setOpaque(false);
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = 0;
        gbc.weightx = 1.0;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.anchor = GridBagConstraints.NORTHWEST;

        int row = 0;
        gbc.gridy = row++;
        gbc.insets = new Insets(4, 0, 3, 0);
        form.add(fieldLabel("Forwarding"), gbc);
        gbc.gridy = row++;
        gbc.insets = new Insets(0, 0, 8, 0);
        form.add(forwarding, gbc);

        gbc.gridy = row++;
        gbc.insets = new Insets(0, 0, 10, 0);
        form.add(firstHalf, gbc);

        gbc.gridy = row++;
        gbc.insets = new Insets(2, 0, 3, 0);
        form.add(fieldLabel("Branch resolution"), gbc);
        gbc.gridy = row++;
        gbc.insets = new Insets(0, 0, 10, 0);
        form.add(branchStage, gbc);

        gbc.gridy = row++;
        gbc.insets = new Insets(2, 0, 3, 0);
        form.add(fieldLabel("Branch policy"), gbc);
        gbc.gridy = row++;
        gbc.insets = new Insets(0, 0, 10, 0);
        form.add(branchPolicy, gbc);

        gbc.gridy = row++;
        gbc.insets = new Insets(2, 0, 3, 0);
        form.add(fieldLabel("Predictor entries"), gbc);
        gbc.gridy = row++;
        gbc.insets = new Insets(0, 0, 10, 0);
        form.add(predictorSize, gbc);

        gbc.gridy = row++;
        gbc.insets = new Insets(0, 0, 8, 0);
        form.add(delaySlot, gbc);

        gbc.gridy = row++;
        gbc.insets = new Insets(2, 0, 3, 0);
        form.add(fieldLabel("Execute latency"), gbc);
        gbc.gridy = row++;
        gbc.insets = new Insets(0, 0, 8, 0);
        form.add(executeUnits, gbc);

        gbc.gridy = row++;
        gbc.insets = new Insets(2, 0, 3, 0);
        form.add(fieldLabel("Instruction cache"), gbc);
        gbc.gridy = row++;
        gbc.insets = new Insets(0, 0, 8, 0);
        form.add(instructionCache, gbc);

        gbc.gridy = row++;
        gbc.insets = new Insets(2, 0, 3, 0);
        form.add(fieldLabel("Data cache"), gbc);
        gbc.gridy = row++;
        gbc.insets = new Insets(0, 0, 8, 0);
        form.add(dataCache, gbc);

        gbc.gridy = row++;
        gbc.insets = new Insets(2, 0, 3, 0);
        form.add(fieldLabel("L2 cache"), gbc);
        gbc.gridy = row++;
        gbc.insets = new Insets(0, 0, 8, 0);
        form.add(secondLevelCache, gbc);

        gbc.gridy = row++;
        gbc.insets = new Insets(2, 0, 3, 0);
        form.add(fieldLabel("TLB"), gbc);
        gbc.gridy = row++;
        gbc.insets = new Insets(0, 0, 8, 0);
        form.add(tlbBox, gbc);

        gbc.gridy = row++;
        gbc.insets = new Insets(0, 0, 4, 0);
        form.add(earlyOut, gbc);
        gbc.gridy = row++;
        gbc.insets = new Insets(0, 0, 4, 0);
        form.add(syscallTrap, gbc);
        gbc.gridy = row++;
        gbc.insets = new Insets(0, 0, 4, 0);
        form.add(unifiedMemory, gbc);
        gbc.gridy = row++;
        gbc.insets = new Insets(0, 0, 8, 0);
        form.add(slowSyscalls, gbc);

        gbc.gridy = row;
        gbc.weighty = 1.0;
        gbc.fill = GridBagConstraints.BOTH;
        form.add(Box.createVerticalGlue(), gbc);

        configCard.add(form, BorderLayout.CENTER);

        JPanel footer = new JPanel(new BorderLayout());
        footer.setOpaque(false);
        footer.setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 0));
        footer.add(darkTheme, BorderLayout.WEST);
        darkTheme.addActionListener(event -> applyTheme(darkTheme.isSelected()));
        configCard.add(footer, BorderLayout.SOUTH);

        return configCard;
    }

    private JLabel fieldLabel(String text) {
        JLabel label = new JLabel(text);
        label.setFont(label.getFont().deriveFont(Font.BOLD, 11f));
        mutedLabels.add(label);
        return label;
    }

    private static JLabel sectionTitle(String text) {
        JLabel label = new JLabel(text);
        label.setFont(label.getFont().deriveFont(Font.BOLD, 12f));
        label.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));
        return label;
    }

    private static void styleTable(JTable table) {
        table.setRowHeight(26);
        table.setIntercellSpacing(new Dimension(1, 1));
        table.getTableHeader().setPreferredSize(new Dimension(0, 26));
        table.getTableHeader().setReorderingAllowed(false);
    }

    /** Applies the selected palette to the complete analyzer, not only the pipeline canvas. */
    private void applyTheme(boolean dark) {
        Theme palette = dark ? Theme.dark() : Theme.light();
        currentTheme = palette;
        diagram.setTheme(palette);
        cpiStack.setTheme(palette);
        applyThemeTo(this, palette);

        setBackground(palette.background);
        summaryCard.setBackground(palette.surface);
        summaryCard.setBorder(palette.cardBorder(7, 12, 7, 12));
        summaryLabel.setForeground(palette.text);

        configCard.setBackground(palette.surface);
        configCard.setBorder(palette.cardBorder(10, 12, 10, 12));

        statsCard.setBackground(palette.surface);
        statsCard.setBorder(palette.cardBorder(8, 12, 8, 12));

        diagnosisBar.setBackground(palette.accentSurface);
        diagnosisBar.setBorder(palette.cardBorder(4, 10, 4, 10));
        diagnosisLabel.setForeground(palette.text);

        detailCard.setBackground(palette.surface);
        detailCard.setBorder(palette.cardBorder(8, 10, 8, 10));
        detailArea.setBackground(palette.surfaceAlt);
        detailArea.setForeground(palette.text);
        detailArea.setCaretColor(palette.text);

        palette.styleButton(exportDesignBtn, false);
        palette.styleButton(submitPredictionBtn, true);

        explanationBanner.setForeground(explanations.isEmpty() ? palette.mutedText : palette.text);
        cyclesValue.setForeground(palette.text);
        cpiValue.setForeground(palette.accent);
        for (JLabel muted : mutedLabels) muted.setForeground(palette.mutedText);
        updateTabColors();
        updateHazardChips(cpiStack.schedule);

        if (themeListener != null) themeListener.themeChanged(palette);
        revalidate();
        repaint();
    }

    private void updateTabColors() {
        int sel = tabs.getSelectedIndex();
        for (int i = 0; i < tabs.getTabCount(); i++) {
            tabs.setBackgroundAt(i, currentTheme.background);
            tabs.setForegroundAt(i, (currentTheme.dark && i == sel)
                    ? new Color(25, 30, 38)
                    : currentTheme.text);
        }
    }

    private void applyThemeTo(Component component, Theme palette) {
        if (component == diagram || component instanceof PipelineDiagramPanel) {
            return;
        }
        if (component instanceof JTable) {
            JTable table = (JTable) component;
            table.setBackground(palette.surface);
            table.setForeground(palette.text);
            table.setGridColor(palette.grid);
            table.setSelectionBackground(palette.selection);
            table.setSelectionForeground(palette.text);
            table.setFillsViewportHeight(true);
            table.getTableHeader().setBackground(palette.surfaceAlt);
            table.getTableHeader().setForeground(palette.text);
        } else if (component instanceof JTextArea) {
            JTextArea area = (JTextArea) component;
            area.setBackground(palette.surfaceAlt);
            area.setForeground(palette.text);
            area.setCaretColor(palette.text);
        } else if (component instanceof JScrollPane) {
            component.setBackground(palette.surface);
            ((JScrollPane) component).setBorder(palette.cardBorder());
            ((JScrollPane) component).getViewport().setBackground(palette.surface);
        } else if (component instanceof JCheckBox) {
            component.setBackground(palette.surface);
            component.setForeground(palette.text);
        } else if (component instanceof javax.swing.AbstractButton) {
            component.setBackground(palette.surface);
            component.setForeground(palette.text);
        } else if (component instanceof JLabel) {
            component.setForeground(palette.text);
            if (component.isOpaque()) component.setBackground(palette.surfaceAlt);
        } else if (component instanceof JPanel || component instanceof JTabbedPane || component instanceof JSplitPane) {
            component.setBackground(palette.background);
            component.setForeground(palette.text);
        } else {
            component.setBackground(palette.surface);
            component.setForeground(palette.text);
        }
        if (component instanceof java.awt.Container) {
            for (Component child : ((java.awt.Container) component).getComponents()) applyThemeTo(child, palette);
        }
    }

    private JPanel statsPanel() {
        diagnosisBar.add(diagnosisLabel, BorderLayout.CENTER);
        diagnosisBar.setVisible(false);
        statsCard.add(diagnosisBar, BorderLayout.NORTH);

        JPanel kpiRow = new JPanel();
        kpiRow.setLayout(new BoxLayout(kpiRow, BoxLayout.X_AXIS));
        kpiRow.setOpaque(false);

        kpiRow.add(kpiTile("Cycles", cyclesValue));
        kpiRow.add(Box.createHorizontalStrut(10));
        kpiRow.add(kpiTile("CPI", cpiValue));
        kpiRow.add(Box.createHorizontalStrut(12));

        hazardChipsPanel.setOpaque(false);
        updateHazardChips(null);
        kpiRow.add(hazardChipsPanel);

        statsCard.add(kpiRow, BorderLayout.WEST);
        statsCard.add(cpiStack, BorderLayout.CENTER);
        statsCard.setPreferredSize(new Dimension(900, 96));
        return statsCard;
    }

    private JPanel kpiTile(String title, JLabel valueLabel) {
        JPanel tile = new JPanel(new BorderLayout(0, 2));
        tile.setOpaque(false);
        JLabel caption = new JLabel(title.toUpperCase());
        caption.setFont(caption.getFont().deriveFont(Font.BOLD, 10f));
        caption.setForeground(currentTheme.mutedText);
        mutedLabels.add(caption);
        valueLabel.setFont(valueLabel.getFont().deriveFont(Font.BOLD, 18f));
        tile.add(caption, BorderLayout.NORTH);
        tile.add(valueLabel, BorderLayout.CENTER);
        tile.setPreferredSize(new Dimension(74, 46));
        return tile;
    }

    private void updateHazardChips(PipelineSchedule schedule) {
        hazardChipsPanel.removeAll();
        if (schedule == null) {
            JLabel idle = pillLabel("No trace", currentTheme.surfaceAlt, currentTheme.mutedText);
            hazardChipsPanel.add(idle);
        } else {
            StringBuilder tooltip = new StringBuilder("<html>");
            int active = 0;
            for (StallCause cause : StallCause.values()) {
                int count = schedule.statistics().cyclesLostByCause.get(cause).intValue();
                tooltip.append(Theme.causeShortName(cause)).append(": ").append(count).append("<br>");
                if (count > 0) {
                    active++;
                    hazardChipsPanel.add(pillLabel(
                            Theme.causeShortName(cause) + ": " + count,
                            currentTheme.causeTint(cause),
                            currentTheme.cause(cause)));
                }
            }
            tooltip.append("</html>");
            if (active == 0) {
                JLabel clean = pillLabel("0 stalls", currentTheme.surfaceAlt, new Color(22, 163, 74));
                clean.setToolTipText(tooltip.toString());
                hazardChipsPanel.add(clean);
            } else {
                hazardChipsPanel.setToolTipText(tooltip.toString());
            }
        }
        hazardChipsPanel.revalidate();
        hazardChipsPanel.repaint();
    }

    private JLabel pillLabel(String text, Color bg, Color fg) {
        JLabel label = new JLabel(text);
        label.setOpaque(true);
        label.setBackground(bg);
        label.setForeground(fg);
        label.setFont(label.getFont().deriveFont(Font.BOLD, 11.5f));
        label.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Theme.blend(bg, fg, 0.35), 1),
                BorderFactory.createEmptyBorder(4, 9, 4, 9)));
        return label;
    }

    private static void setControlHeight(Component comp, int height) {
        Dimension size = comp.getPreferredSize();
        comp.setPreferredSize(new Dimension(Math.max(160, size.width), height));
        comp.setMaximumSize(new Dimension(Integer.MAX_VALUE, height));
    }

    private final class AttributionTableModel extends AbstractTableModel {
        private final String[] columns = {"Line", "Lost", "Load-Use", "RAW", "Branch Op", "Flush", "Multi-cycle", "I-miss", "D-miss", "Exception", "Structural", "TLB", "Producers", "Resolution"};
        public int getRowCount() { return attribution == null ? 0 : attribution.lines.size(); }
        public int getColumnCount() { return columns.length; }
        public String getColumnName(int column) { return columns[column]; }
        public Object getValueAt(int row, int column) {
            PipelineAttribution.LineAttribution line = attribution.lines.get(row);
            if (column == 0) return line.sourceLine;
            if (column == 1) return line.cyclesLost;
            if (column >= 2 && column <= 11) return line.cyclesByCause.get(StallCause.values()[column - 2]);
            if (column == 12) return line.producerLines.toString();
            boolean removable = false;
            for (PipelineAttribution.StallEvent event : attribution.events) if (event.consumerLine == line.sourceLine && event.hardwareRemovable) removable = true;
            return removable ? "hardware-removable" : "code-change";
        }
    }

    private final class DesignTableModel extends AbstractTableModel {
        private final String[] columns = {"Forwarding", "Branch stage", "Predictor", "Delay slot", "Cycles", "CPI", "Best"};
        public int getRowCount() { return designSpace == null ? 0 : designSpace.entries.size(); }
        public int getColumnCount() { return columns.length; }
        public String getColumnName(int column) { return columns[column]; }
        public Object getValueAt(int row, int column) {
            PipelineDesignSpace.Entry entry = designSpace.entries.get(row);
            switch (column) {
                case 0: return entry.config.forwardingMode;
                case 1: return entry.config.branchResolutionStage;
                case 2: return entry.config.branchPolicy;
                case 3: return entry.config.delaySlotEnabled;
                case 4: return entry.schedule.totalCycles();
                case 5: return String.format("%.3f", entry.schedule.statistics().cpi);
                default: return entry.best ? "BEST" : "";
            }
        }
    }

    private final class EventTableModel extends AbstractTableModel {
        private final String[] columns = {"Cause", "Consumer", "Producer", "Reg", "Resolution", "Summary"};
        public int getRowCount() { return attribution == null ? 0 : attribution.events.size(); }
        public int getColumnCount() { return columns.length; }
        public String getColumnName(int column) { return columns[column]; }
        public Object getValueAt(int row, int column) {
            PipelineAttribution.StallEvent event = attribution.events.get(row);
            switch (column) {
                case 0: return Theme.causeShortName(event.cause);
                case 1: return event.consumerLine;
                case 2: return event.producerLine;
                case 3: return event.register < 0 ? "\u2014" : event.register;
                case 4: return event.hardwareRemovable ? "hardware-removable" : "code-change only";
                case 5: {
                    for (HazardExplanation exp : explanations) {
                        if (exp.hazardType == event.cause && exp.consumerLine == event.consumerLine) {
                            return exp.summary;
                        }
                    }
                    return "\u2014";
                }
                default: return "";
            }
        }
    }

    private final class ExplanationTableModel extends AbstractTableModel {
        private final String[] columns = {"Cycle", "Hazard", "Penalty", "Consumer", "Producer", "Reg", "Summary", "Fix hint"};
        public int getRowCount() { return explanations.size(); }
        public int getColumnCount() { return columns.length; }
        public String getColumnName(int column) { return columns[column]; }
        public Object getValueAt(int row, int column) {
            if (row < 0 || row >= explanations.size()) return "";
            HazardExplanation exp = explanations.get(row);
            switch (column) {
                case 0: return exp.cycle > 0 ? "C" + exp.cycle : "\u2014";
                case 1: return exp.hazardType;
                case 2: return exp.flushedCycles > 0 ? exp.flushedCycles + (exp.flushedCycles == 1 ? " flush" : " flushes")
                                                     : exp.stallCycles + (exp.stallCycles == 1 ? " stall" : " stalls");
                case 3: return exp.consumerInstruction != null ? exp.consumerInstruction : "\u2014";
                case 4: return exp.producerInstruction != null ? exp.producerInstruction : "\u2014";
                case 5: return exp.register != null ? exp.register : "\u2014";
                case 6: return hideExplanations.isSelected() ? "[Hidden in quiz mode]" : exp.summary;
                case 7: return hideExplanations.isSelected() ? "[Hidden]" : exp.fixHint;
                default: return "";
            }
        }
    }

    private static final class PredictionTableModel extends AbstractTableModel {
        private DynamicTraceRecorder.TraceResult trace;
        private final Map<Integer,Integer> answers = new java.util.LinkedHashMap<Integer,Integer>();
        void setTrace(DynamicTraceRecorder.TraceResult value) {
            trace = value; answers.clear();
            if (value != null) for (int i = 0; i < value.entries.size(); i++) answers.put(Integer.valueOf(i), Integer.valueOf(0));
            fireTableDataChanged();
        }
        Map<Integer,Integer> answers() { return new java.util.LinkedHashMap<Integer,Integer>(answers); }
        public int getRowCount() { return trace == null ? 0 : trace.entries.size(); }
        public int getColumnCount() { return 3; }
        public String getColumnName(int column) { return new String[] {"Instruction", "Line", "Predicted stalls"}[column]; }
        public Object getValueAt(int row, int column) {
            DynamicTraceRecorder.TraceEntry entry = trace.entries.get(row);
            if (column == 0) return entry.statement.getPrintableBasicAssemblyStatement();
            if (column == 1) return entry.sourceLine;
            return answers.get(Integer.valueOf(row));
        }
        public boolean isCellEditable(int row, int column) { return column == 2; }
        public void setValueAt(Object value, int row, int column) {
            if (column != 2) return;
            try { answers.put(Integer.valueOf(row), Integer.valueOf(Math.max(0, Integer.parseInt(String.valueOf(value))))); }
            catch (NumberFormatException ignored) { }
            fireTableCellUpdated(row, column);
        }
    }

    private static final class CpiStackPanel extends JPanel {
        private PipelineSchedule schedule;
        private Theme theme = Theme.light();

        CpiStackPanel() {
            setOpaque(false);
        }

        void setTheme(Theme theme) {
            this.theme = theme == null ? Theme.light() : theme;
            repaint();
        }

        void setStatistics(PipelineSchedule schedule) {
            this.schedule = schedule;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            Graphics2D g = (Graphics2D) graphics.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

            int padX = 4;
            int width = Math.max(100, getWidth() - padX * 2);

            g.setFont(theme.small(getFont()).deriveFont(Font.BOLD, 11.5f));
            g.setColor(theme.text);
            g.drawString("CPI Breakdown", padX, 14);

            String cpiLabel = schedule != null && schedule.statistics().instructionCount > 0
                    ? String.format("%.3f CPI", schedule.statistics().cpi)
                    : "Base 1.000";
            FontMetrics fm = g.getFontMetrics();
            g.setColor(theme.mutedText);
            g.drawString(cpiLabel, padX + width - fm.stringWidth(cpiLabel), 14);

            int barY = 22;
            int barH = 16;
            Color baseColor = theme.dark ? new Color(76, 130, 196) : new Color(96, 165, 250);
            Color drainColor = theme.dark ? new Color(95, 108, 128) : new Color(203, 213, 225);

            g.setColor(theme.surfaceAlt);
            g.fillRoundRect(padX, barY, width, barH, 8, 8);

            if (schedule != null && schedule.statistics().instructionCount > 0) {
                java.awt.Shape oldClip = g.getClip();
                g.clip(new RoundRectangle2D.Double(padX, barY, width, barH, 8, 8));

                double totalCpi = Math.max(1.0, schedule.statistics().cpi);
                double unit = width / totalCpi;
                int cursor = padX;

                int baseW = (int) Math.round(unit);
                g.setColor(baseColor);
                g.fillRect(cursor, barY, baseW, barH);
                cursor += baseW;

                int drainW = (int) Math.round(unit * (4.0 / schedule.statistics().instructionCount));
                g.setColor(drainColor);
                g.fillRect(cursor, barY, drainW, barH);
                cursor += drainW;

                StallCause[] causes = StallCause.values();
                for (int i = 0; i < causes.length; i++) {
                    int count = schedule.statistics().cyclesLostByCause.get(causes[i]);
                    if (count <= 0) continue;
                    int segW = Math.max(3, (int) Math.round(unit * ((double) count / schedule.statistics().instructionCount)));
                    g.setColor(theme.cause(causes[i]));
                    g.fillRect(cursor, barY, segW, barH);
                    cursor += segW;
                }
                g.setClip(oldClip);
            }

            g.setColor(theme.border);
            g.drawRoundRect(padX, barY, width, barH, 8, 8);

            // Compact inline legend
            int legendY = barY + barH + 17;
            int lx = padX;
            g.setFont(theme.small(getFont()));
            FontMetrics lfm = g.getFontMetrics();
            lx = drawLegendItem(g, lfm, lx, legendY, baseColor, "Base 1.0");
            lx = drawLegendItem(g, lfm, lx, legendY, drainColor, "Drain");
            for (StallCause cause : StallCause.values()) {
                String label = Theme.causeShortName(cause);
                int itemW = 10 + 4 + lfm.stringWidth(label) + 12;
                if (lx > padX && lx + itemW > padX + width) break;
                lx = drawLegendItem(g, lfm, lx, legendY, theme.cause(cause), label);
            }

            g.dispose();
        }

        private int drawLegendItem(Graphics2D g, FontMetrics fm, int x, int y, Color color, String text) {
            g.setColor(color);
            g.fillRoundRect(x, y - 8, 9, 9, 3, 3);
            g.setColor(theme.mutedText);
            g.drawString(text, x + 13, y);
            return x + 13 + fm.stringWidth(text) + 12;
        }
    }

    private final class MultiLineCellRenderer extends JTextArea implements TableCellRenderer {
        MultiLineCellRenderer() {
            setLineWrap(true);
            setWrapStyleWord(true);
            setOpaque(true);
            setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value,
                boolean isSelected, boolean hasFocus, int row, int column) {
            String text = value != null ? value.toString() : "";
            setText(text);
            setFont(table.getFont());
            if (isSelected) {
                setBackground(table.getSelectionBackground());
                setForeground(table.getSelectionForeground());
            } else {
                setBackground(row % 2 == 0 ? currentTheme.surface : currentTheme.surfaceAlt);
                setForeground(currentTheme.text);
            }
            if (!text.isEmpty() && !text.equals("\u2014") && !text.startsWith("[Hidden")) {
                setToolTipText("<html><body style='width: 380px; font-family: sans-serif; font-size: 11px;'>"
                        + escapeHtml(text) + "</body></html>");
            } else {
                setToolTipText(null);
            }
            return this;
        }
    }

    private void updateRowHeights() {
        for (int row = 0; row < explanationTable.getRowCount(); row++) {
            int rowHeight = 52;
            for (int col = 6; col <= 7 && col < explanationTable.getColumnCount(); col++) {
                TableCellRenderer renderer = explanationTable.getCellRenderer(row, col);
                Component comp = explanationTable.prepareRenderer(renderer, row, col);
                int colWidth = explanationTable.getColumnModel().getColumn(col).getWidth();
                if (colWidth > 0) {
                    comp.setSize(colWidth, 1000);
                    int h = comp.getPreferredSize().height + 12;
                    if (h > rowHeight) rowHeight = h;
                }
            }
            if (explanationTable.getRowHeight(row) != rowHeight) {
                explanationTable.setRowHeight(row, rowHeight);
            }
        }
    }

    private static String escapeHtml(String text) {
        if (text == null) return "";
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
