package mars.simulator.pipeline;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.GridLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import javax.swing.BorderFactory;
import javax.swing.JComboBox;
import javax.swing.JCheckBox;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JSpinner;
import javax.swing.JTable;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;
import javax.swing.event.ChangeEvent;
import javax.swing.event.ChangeListener;
import javax.swing.event.TableColumnModelListener;
import javax.swing.event.TableColumnModelEvent;
import javax.swing.event.ListSelectionEvent;
import javax.swing.table.AbstractTableModel;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;

import mars.simulator.pipeline.model.HazardExplanation;
import mars.simulator.pipeline.model.HazardExplainer;
import mars.simulator.pipeline.model.PipelineConfig;
import mars.simulator.pipeline.model.PipelineAttribution;
import mars.simulator.pipeline.model.PipelineDesignSpace;
import mars.simulator.pipeline.model.PipelineSchedule;
import mars.simulator.pipeline.model.StallCause;
import mars.simulator.pipeline.model.PredictFirstAnalyzer;

/** Research pipeline view: configuration, virtualized diagram window, and statistics. */
public final class ResearchPipelinePane extends JPanel {
    public interface ConfigListener { void configChanged(PipelineConfig config); }
    public interface LineListener { void lineSelected(int line); }
    public interface PredictionListener { void submitted(Map<Integer,Integer> answers, PredictFirstAnalyzer.Diagnosis diagnosis); }
    private final JComboBox<PipelineConfig.ForwardingMode> forwarding = new JComboBox<PipelineConfig.ForwardingMode>(PipelineConfig.ForwardingMode.values());
    private final JCheckBox firstHalf = new JCheckBox("WB writes first half-cycle", true);
    private final JComboBox<PipelineConfig.BranchResolutionStage> branchStage = new JComboBox<PipelineConfig.BranchResolutionStage>(PipelineConfig.BranchResolutionStage.values());
    private final JComboBox<PipelineConfig.BranchPolicy> branchPolicy = new JComboBox<PipelineConfig.BranchPolicy>(PipelineConfig.BranchPolicy.values());
    private final JCheckBox delaySlot = new JCheckBox("Delay slot enabled", false);
    private final JCheckBox darkTheme = new JCheckBox("Dark theme", false);
    private final JSpinner predictorSize = new JSpinner(new javax.swing.SpinnerNumberModel(64, 1, 4096, 1));
    private final PipelineDiagramPanel diagram = new PipelineDiagramPanel();
    private final JLabel cycles = new JLabel("Cycles: \u2014");
    private final JLabel cpi = new JLabel("CPI: \u2014");
    private final Map<StallCause, JLabel> causeLabels = new EnumMap<StallCause, JLabel>(StallCause.class);
    private final CpiStackPanel cpiStack = new CpiStackPanel();
    private static final Map<StallCause, Color> CAUSE_COLORS;
    static {
        Map<StallCause, Color> map = new EnumMap<StallCause, Color>(StallCause.class);
        map.put(StallCause.LOAD_USE, new Color(255, 205, 120));
        map.put(StallCause.RAW_NO_FORWARD, new Color(255, 160, 160));
        map.put(StallCause.BRANCH_OPERAND, new Color(205, 180, 255));
        map.put(StallCause.CONTROL_FLUSH, new Color(150, 210, 255));
        map.put(StallCause.STRUCTURAL, new Color(190, 190, 190));
        CAUSE_COLORS = Collections.unmodifiableMap(map);
    }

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
                    return "<html><b>" + exp.hazardType + "</b>: " + escapeHtml(exp.summary) + "</html>";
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
                    if (hideExplanations.isSelected()) return "Quiz mode is active \u2014 uncheck 'Hide explanations' to reveal.";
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
    private final JCheckBox hideExplanations = new JCheckBox("Hide explanations (study / quiz mode)", false);
    private final JLabel explanationBanner = new JLabel("No analysis yet. Choose Analyze or Samples to begin.");
    private final JTextArea detailArea = new JTextArea(4, 50);
    private final JLabel detailTitle = new JLabel("Select a hazard to view detailed explanation");
    private final JLabel detailStages = new JLabel(" ");
    private final JLabel detailHint = new JLabel(" ");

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
    private final CardLayout centerLayout = new CardLayout();
    private final JPanel center = new JPanel(centerLayout);
    private final PredictionTableModel predictionModel = new PredictionTableModel();
    private final JTable predictionTable = new JTable(predictionModel);
    private final JLabel diagnosisLabel = new JLabel(" ");
    private final JLabel summaryLabel = new JLabel("No analysis yet. Choose Analyze or Samples to begin.");
    private PipelineAttribution attribution;
    private PipelineDesignSpace designSpace;
    private ConfigListener listener;
    private LineListener lineListener;
    private PredictionListener predictionListener;

    public ResearchPipelinePane() {
        super(new BorderLayout(6, 6));
        forwarding.setSelectedItem(PipelineConfig.ForwardingMode.FULL);
        branchStage.setSelectedItem(PipelineConfig.BranchResolutionStage.EX);
        branchPolicy.setSelectedItem(PipelineConfig.BranchPolicy.STALL);
        setComboHeight(forwarding); setComboHeight(branchStage); setComboHeight(branchPolicy);
        add(configPanel(), BorderLayout.WEST);
        setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        summaryLabel.setBorder(BorderFactory.createEmptyBorder(5, 8, 5, 8));
        add(summaryLabel, BorderLayout.NORTH);
        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("Pipeline diagram", diagram);
        tabs.addTab("Source attribution", attributionPanel());
        tabs.addTab("Design space", designPanel());
        tabs.addTab("Why? Explanations", explanationsPanel());
        center.add(tabs, "analysis");
        center.add(predictionPanel(), "prediction");
        add(center, BorderLayout.CENTER);
        add(statsPanel(), BorderLayout.SOUTH);
        ActionListener changed = new ActionListener() { public void actionPerformed(ActionEvent event) { notifyConfigChanged(); } };
        forwarding.addActionListener(changed); branchStage.addActionListener(changed); branchPolicy.addActionListener(changed); delaySlot.addActionListener(changed);
        firstHalf.addActionListener(changed);
        predictorSize.addChangeListener(new ChangeListener() { public void stateChanged(ChangeEvent event) { notifyConfigChanged(); } });
        forwarding.setToolTipText("Choose which results can be forwarded to dependent instructions.");
        firstHalf.setToolTipText("When enabled, a register written in WB can be read in ID during the same cycle.");
        branchStage.setToolTipText("Select the pipeline stage where a branch decision is resolved.");
        branchPolicy.setToolTipText("Choose how control hazards are handled.");
        predictorSize.setToolTipText("Number of entries in the branch-predictor table.");
        delaySlot.setToolTipText("Model the architectural MIPS branch delay slot.");
        darkTheme.setToolTipText("Switch the complete analyzer interface between light and dark themes.");
        applyTheme(false);
    }

    public void setConfigListener(ConfigListener listener) { this.listener = listener; }
    public void setLineListener(LineListener listener) { this.lineListener = listener; }
    public void setPredictionListener(PredictionListener listener) { this.predictionListener = listener; }
    public PipelineConfig getConfig() {
        return new PipelineConfig((PipelineConfig.ForwardingMode) forwarding.getSelectedItem(), firstHalf.isSelected(),
                (PipelineConfig.BranchResolutionStage) branchStage.getSelectedItem(),
                (PipelineConfig.BranchPolicy) branchPolicy.getSelectedItem(), delaySlot.isSelected(),
                ((Integer) predictorSize.getValue()).intValue());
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
        summaryLabel.setText("<html><b>" + PipelineStory.summary(trace, schedule) + "</b></html>");
        attribution = computedAttribution;
        designSpace = computedDesign;
        explanations.clear();
        if (computedExplanations != null) explanations.addAll(computedExplanations);
        ((AttributionTableModel) attributionTable.getModel()).fireTableDataChanged();
        ((EventTableModel) eventTable.getModel()).fireTableDataChanged();
        ((DesignTableModel) designTable.getModel()).fireTableDataChanged();
        explanationModel.fireTableDataChanged();
        if (explanations.isEmpty()) {
            explanationBanner.setText(schedule == null ? "No analysis yet." : "No hazards detected \u2014 pipeline executes with 0 stalls or flushes.");
            explanationBanner.setForeground(schedule == null ? Color.DARK_GRAY : new Color(0, 130, 0));
            updateDetailSelection();
        } else {
            explanationBanner.setText(explanations.size() + (explanations.size() == 1 ? " hazard explanation generated." : " hazard explanations generated."));
            explanationBanner.setForeground(Color.DARK_GRAY);
            explanationTable.getSelectionModel().setSelectionInterval(0, 0);
            updateRowHeights();
        }
        if (schedule == null) { cycles.setText("Cycles: \u2014"); cpi.setText("CPI: \u2014"); return; }
        cycles.setText("Cycles: " + schedule.statistics().totalCycles);
        cpi.setText(String.format("CPI: %.3f", schedule.statistics().cpi));
        for (StallCause cause : StallCause.values()) causeLabels.get(cause).setText(cause + ": " + schedule.statistics().cyclesLostByCause.get(cause));
        cpiStack.setStatistics(schedule);
    }
    public void reset() {
        diagram.reset();
        cycles.setText("Cycles: \u2014");
        cpi.setText("CPI: \u2014");
        summaryLabel.setText("No analysis yet. Choose Analyze or Samples to begin.");
        explanations.clear();
        explanationModel.fireTableDataChanged();
        explanationBanner.setText("No analysis yet. Choose Analyze or Samples to begin.");
        explanationBanner.setForeground(Color.DARK_GRAY);
        updateDetailSelection();
    }
    public void stopAnimations() { diagram.stopAnimations(); }

    /** Shows predictions before the generated schedule is made visible. */
    public void beginPrediction(DynamicTraceRecorder.TraceResult trace, PipelineConfig config) {
        predictionModel.setTrace(trace);
        diagnosisLabel.setText(" ");
        centerLayout.show(center, "prediction");
    }

    public void showDiagnosis(PredictFirstAnalyzer.Diagnosis diagnosis) {
        if (diagnosis != null) diagnosisLabel.setText("<html><body style='width: 700px'>"
                + "Diagnosis: " + diagnosis.bestMatches
                + " (" + diagnosis.bestAgreement + "/" + diagnosis.comparedAnswers + " instructions correct) \u2014 "
                + diagnosis.feedback + " Follow-up: " + diagnosis.followUpExercise + "</body></html>");
    }

    private JPanel predictionPanel() {
        JPanel panel = new JPanel(new BorderLayout(6, 6));
        panel.setBorder(BorderFactory.createTitledBorder("Predict first \u2014 schedule hidden until submission"));
        predictionTable.setFillsViewportHeight(true);
        panel.add(new JScrollPane(predictionTable), BorderLayout.CENTER);
        JButton submit = new JButton("Submit predictions");
        submit.addActionListener(event -> {
            if (predictionListener != null) predictionListener.submitted(predictionModel.answers(), null);
        });
        JPanel bottom = new JPanel(new BorderLayout());
        bottom.add(submit, BorderLayout.WEST);
        bottom.add(diagnosisLabel, BorderLayout.CENTER);
        panel.add(bottom, BorderLayout.SOUTH);
        return panel;
    }

    private JPanel attributionPanel() {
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
        JPanel panel = new JPanel(new BorderLayout());
        eventTable.setAutoCreateRowSorter(true);
        eventTable.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        int[] evWidths = {130, 105, 105, 75, 140, 480};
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
        javax.swing.JSplitPane split = new javax.swing.JSplitPane(javax.swing.JSplitPane.VERTICAL_SPLIT,
                new JScrollPane(attributionTable), new JScrollPane(eventTable));
        split.setResizeWeight(0.55);
        panel.add(split, BorderLayout.CENTER);
        return panel;
    }

    private JPanel explanationsPanel() {
        JPanel panel = new JPanel(new BorderLayout(6, 6));
        panel.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));

        JPanel top = new JPanel(new BorderLayout(8, 0));
        JPanel leftTop = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 4, 0));
        leftTop.add(hideExplanations);
        top.add(leftTop, BorderLayout.WEST);
        explanationBanner.setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 10));
        explanationBanner.setFont(explanationBanner.getFont().deriveFont(Font.BOLD));
        top.add(explanationBanner, BorderLayout.CENTER);
        panel.add(top, BorderLayout.NORTH);

        hideExplanations.addActionListener(event -> {
            explanationModel.fireTableDataChanged();
            updateDetailSelection();
            updateRowHeights();
        });

        explanationTable.setAutoCreateRowSorter(true);
        explanationTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        explanationTable.setRowHeight(56);
        explanationTable.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);

        int[] prefWidths = {50, 130, 95, 230, 210, 65, 560, 520};
        int[] minWidths  = {45, 110, 85, 180, 160, 50, 320, 280};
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
                    setText(cause.name());
                    setHorizontalAlignment(SwingConstants.CENTER);
                    setFont(getFont().deriveFont(Font.BOLD));
                    if (!isSelected) {
                        Color bg = CAUSE_COLORS.get(cause);
                        if (bg != null) setBackground(bg);
                        setForeground(Color.BLACK);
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

        JPanel detailCard = new JPanel(new BorderLayout(6, 4));
        detailCard.setBorder(BorderFactory.createTitledBorder("Detailed breakdown"));
        detailTitle.setFont(detailTitle.getFont().deriveFont(Font.BOLD, 12f));
        detailCard.add(detailTitle, BorderLayout.NORTH);

        detailArea.setEditable(false);
        detailArea.setLineWrap(true);
        detailArea.setWrapStyleWord(true);
        detailArea.setBackground(new Color(248, 248, 250));
        detailArea.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        detailCard.add(new JScrollPane(detailArea), BorderLayout.CENTER);

        JPanel bottomInfo = new JPanel(new GridLayout(2, 1, 4, 4));
        bottomInfo.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        bottomInfo.add(detailStages);
        bottomInfo.add(detailHint);
        detailCard.add(bottomInfo, BorderLayout.SOUTH);

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT,
                new JScrollPane(explanationTable), detailCard);
        split.setResizeWeight(0.65);
        panel.add(split, BorderLayout.CENTER);
        return panel;
    }

    private void updateDetailSelection() {
        int selected = explanationTable.getSelectedRow();
        if (selected < 0 || selected >= explanations.size()) {
            detailTitle.setText("Select a hazard to view detailed explanation");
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
            detailTitle.setText("<html><b>" + exp.hazardType + " (Quiz mode: explanation hidden)</b></html>");
            detailArea.setText("Try to explain why this stall/flush occurred! Uncheck 'Hide explanations' to reveal the full breakdown, data flow stages, and optimization tips.");
            detailStages.setText("Data flow: [Hidden]");
            detailHint.setText("Optimization tip: [Hidden]");
        } else {
            detailTitle.setText("<html><b>" + exp.hazardType + ": " + escapeHtml(exp.summary) + "</b></html>");
            detailArea.setText(exp.detail);
            detailStages.setText("<html><b>Data flow:</b> " + (exp.producerReadyStage != null ? exp.producerReadyStage : "\u2014")
                    + " \u2192 " + (exp.consumerNeedStage != null ? exp.consumerNeedStage : "\u2014") + "</html>");
            detailHint.setText("<html><b>Optimization tip:</b> " + escapeHtml(exp.fixHint) + "</html>");
        }
    }

    private JPanel designPanel() {
        JPanel panel = new JPanel(new BorderLayout(4, 4));
        designTable.setAutoCreateRowSorter(true);
        panel.add(new JScrollPane(designTable), BorderLayout.CENTER);
        JButton export = new JButton("Export CSV");
        export.addActionListener(event -> exportDesignCsv());
        panel.add(export, BorderLayout.SOUTH);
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
        JPanel panel = new JPanel(new GridLayout(0, 1, 3, 3));
        panel.setPreferredSize(new Dimension(258, 310));
        panel.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createTitledBorder("Pipeline configuration"),
                BorderFactory.createEmptyBorder(5, 8, 8, 8)));
        panel.add(new JLabel("Forwarding")); panel.add(forwarding);
        panel.add(firstHalf);
        panel.add(new JLabel("Branch resolution")); panel.add(branchStage);
        panel.add(new JLabel("Branch policy")); panel.add(branchPolicy);
        panel.add(new JLabel("Predictor table entries")); panel.add(predictorSize);
        panel.add(delaySlot);
        panel.add(darkTheme);
        darkTheme.addActionListener(event -> applyTheme(darkTheme.isSelected()));
        return panel;
    }

    /** Applies the selected palette to the complete analyzer, not only the pipeline canvas. */
    private void applyTheme(boolean dark) {
        Theme palette = dark ? Theme.dark() : Theme.light();
        diagram.setTheme(palette);
        applyThemeTo(this, palette);
        summaryLabel.setForeground(palette.text);
        explanationBanner.setForeground(palette.mutedText);
        detailArea.setBackground(palette.surface);
        detailArea.setForeground(palette.text);
        detailArea.setCaretColor(palette.text);
        for (JLabel label : causeLabels.values()) {
            label.setForeground(dark ? palette.text : new Color(45, 50, 58));
            label.setBackground(dark ? new Color(58, 67, 80) : new Color(245, 245, 248));
        }
        revalidate();
        repaint();
    }

    private void applyThemeTo(Component component, Theme palette) {
        if (component instanceof JTable) {
            JTable table = (JTable) component;
            table.setBackground(palette.surface);
            table.setForeground(palette.text);
            table.setGridColor(palette.grid);
            table.setSelectionBackground(palette.dark ? new Color(58, 91, 126) : new Color(214, 231, 247));
            table.setSelectionForeground(palette.text);
            table.setFillsViewportHeight(true);
            table.getTableHeader().setBackground(palette.dark ? new Color(53, 61, 74) : new Color(235, 239, 245));
            table.getTableHeader().setForeground(palette.text);
        } else if (component instanceof JTextArea) {
            JTextArea area = (JTextArea) component;
            area.setBackground(palette.surface);
            area.setForeground(palette.text);
            area.setCaretColor(palette.text);
        } else if (component instanceof javax.swing.JScrollPane) {
            component.setBackground(palette.surface);
            ((javax.swing.JScrollPane) component).getViewport().setBackground(palette.surface);
        } else if (component instanceof javax.swing.AbstractButton) {
            component.setBackground(palette.surface);
            component.setForeground(palette.text);
        } else if (component instanceof JLabel) {
            component.setForeground(palette.text);
            if (component.isOpaque()) component.setBackground(palette.surface);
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
        JPanel panel = new JPanel(new BorderLayout(6, 2));
        panel.setBorder(BorderFactory.createTitledBorder("Statistics"));
        JPanel labels = new JPanel(new GridLayout(0, 2, 8, 2));
        labels.add(cycles); labels.add(cpi);
        for (StallCause cause : StallCause.values()) {
            JLabel label = new JLabel(cause + ": 0", SwingConstants.CENTER);
            label.setOpaque(true); label.setBackground(new Color(245, 245, 248));
            causeLabels.put(cause, label); labels.add(label);
        }
        JScrollPane labelScroll = new JScrollPane(labels);
        labelScroll.setBorder(null);
        labelScroll.setPreferredSize(new Dimension(320, 76));
        panel.add(labelScroll, BorderLayout.WEST);
        panel.add(cpiStack, BorderLayout.CENTER);
        panel.add(diagnosisLabel, BorderLayout.NORTH);
        panel.setPreferredSize(new Dimension(900, 150));
        return panel;
    }

    private static void setComboHeight(JComboBox<?> combo) {
        Dimension size = combo.getPreferredSize();
        combo.setPreferredSize(new Dimension(Math.max(180, size.width), 26));
        combo.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
    }

    private final class AttributionTableModel extends AbstractTableModel {
        private final String[] columns = {"Source line", "Cycles lost", "LOAD_USE", "RAW_NO_FORWARD", "BRANCH_OPERAND", "CONTROL_FLUSH", "Producers", "Counterfactual"};
        public int getRowCount() { return attribution == null ? 0 : attribution.lines.size(); }
        public int getColumnCount() { return columns.length; }
        public String getColumnName(int column) { return columns[column]; }
        public Object getValueAt(int row, int column) {
            PipelineAttribution.LineAttribution line = attribution.lines.get(row);
            if (column == 0) return line.sourceLine;
            if (column == 1) return line.cyclesLost;
            if (column >= 2 && column <= 5) return line.cyclesByCause.get(StallCause.values()[column - 2]);
            if (column == 6) return line.producerLines.toString();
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
        private final String[] columns = {"Cause", "Consumer line", "Producer line", "Register", "Counterfactual", "Why? (Explanation)"};
        public int getRowCount() { return attribution == null ? 0 : attribution.events.size(); }
        public int getColumnCount() { return columns.length; }
        public String getColumnName(int column) { return columns[column]; }
        public Object getValueAt(int row, int column) {
            PipelineAttribution.StallEvent event = attribution.events.get(row);
            switch (column) {
                case 0: return event.cause;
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
        private final String[] columns = {"Cycle", "Hazard type", "Stalls / Flushes", "Consumer", "Producer", "Register", "Why? (Summary)", "Fix hint"};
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
                case 6: return hideExplanations.isSelected() ? "[Hidden - uncheck quiz mode to reveal]" : exp.summary;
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
        public String getColumnName(int column) { return new String[] {"Instruction", "Source line", "Predicted stall cycles"}[column]; }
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
        private final Color[] colors = {new Color(255, 205, 120), new Color(255, 160, 160), new Color(205, 180, 255), new Color(150, 210, 255), new Color(190, 190, 190)};
        void setStatistics(PipelineSchedule schedule) { this.schedule = schedule; repaint(); }
        protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            Graphics2D g = (Graphics2D) graphics;
            g.setFont(g.getFont().deriveFont(Font.BOLD));
            g.drawString("CPI stack (base 1.0 + lost cycles / instructions)", 8, 16);
            int x = 8, y = 25, width = Math.max(80, getWidth() - 16), height = 22;
            g.setColor(new Color(150, 185, 220)); g.fillRect(x, y, width, height);
            if (schedule != null && schedule.statistics().instructionCount > 0) {
                double unit = width / Math.max(1.0, schedule.statistics().cpi);
                int[] used = new int[] {x + (int) unit}; // base CPI = 1.0
                int fill = (int) Math.round(unit * 4.0 / schedule.statistics().instructionCount);
                g.setColor(new Color(205, 215, 225)); g.fillRect(used[0], y, fill, height); used[0] += fill;
                for (int i = 0; i < StallCause.values().length; i++) {
                    int count = schedule.statistics().cyclesLostByCause.get(StallCause.values()[i]);
                    int segment = (int) Math.round(unit * ((double) count / schedule.statistics().instructionCount));
                    g.setColor(colors[i]); g.fillRect(used[0], y, segment, height); used[0] += segment;
                }
                FontMetrics fm = g.getFontMetrics();
                String cpiText = String.format("%.3f", schedule.statistics().cpi);
                int baselineY = y + height + 16;
                g.setColor(Color.DARK_GRAY);
                g.drawString(cpiText, x, baselineY);
                int legendX = x + fm.stringWidth(cpiText) + 16;
                int currentY = baselineY;
                int panelWidth = getWidth();
                for (int i = 0; i < StallCause.values().length; i++) {
                    StallCause cause = StallCause.values()[i];
                    String text = cause.toString();
                    int textWidth = fm.stringWidth(text);
                    int itemWidth = 10 + 4 + textWidth;
                    if (legendX > x && legendX + itemWidth > panelWidth - 8) {
                        legendX = x;
                        currentY += 18;
                    }
                    g.setColor(colors[i]);
                    g.fillRect(legendX, currentY - 9, 10, 10);
                    g.setColor(Color.DARK_GRAY);
                    g.drawString(text, legendX + 14, currentY);
                    legendX += itemWidth + 12;
                }
            }
        }
    }

    private static final class MultiLineCellRenderer extends JTextArea implements TableCellRenderer {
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
                setBackground(row % 2 == 0 ? Color.WHITE : new Color(248, 249, 250));
                setForeground(table.getForeground());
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
            int rowHeight = 56;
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
