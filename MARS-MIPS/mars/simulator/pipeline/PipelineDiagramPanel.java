package mars.simulator.pipeline;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.GridLayout;
import java.awt.Point;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.util.EnumMap;
import java.util.Map;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSlider;
import javax.swing.JSpinner;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingConstants;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;

import mars.ProgramStatement;
import mars.simulator.pipeline.model.PipelineSchedule;
import mars.simulator.pipeline.model.PipelineStage;
import mars.simulator.pipeline.model.StallCause;

/** Standard instruction-row/cycle-column pipeline diagram with a bounded cycle window. */
public final class PipelineDiagramPanel extends JPanel {
    private final DiagramTableModel model = new DiagramTableModel();
    private final JTable table = new JTable(model);
    private final PipelineStageStripPanel stageStrip = new PipelineStageStripPanel();
    private final JSlider cycleScrubber = new JSlider(0, 0, 0);
    private final JSlider speedSlider = new JSlider(25, 400, 100);
    private final JCheckBox animations = new JCheckBox("Animations", true);
    private final JLabel callout = new JLabel(" ");
    private final JButton play = new JButton("Play");
    private final javax.swing.Timer playbackTimer;
    private final JSpinner startSpinner = new JSpinner(new SpinnerNumberModel(1, 1, 1, 1));
    private final JSpinner endSpinner = new JSpinner(new SpinnerNumberModel(1, 1, 1, 1));
    private final JLabel rangeLabel = new JLabel("Cycles 1-1");
    private PipelineSchedule schedule;
    private DynamicTraceRecorder.TraceResult trace;
    private int selectedCycle;
    private double transitionProgress = 1.0;
    private final javax.swing.Timer transitionTimer;
    private Theme theme = Theme.light();

    private static final Map<StallCause, Color> CAUSE_COLORS = new EnumMap<StallCause, Color>(StallCause.class);
    static {
        CAUSE_COLORS.put(StallCause.LOAD_USE, new Color(255, 205, 120));
        CAUSE_COLORS.put(StallCause.RAW_NO_FORWARD, new Color(255, 160, 160));
        CAUSE_COLORS.put(StallCause.BRANCH_OPERAND, new Color(205, 180, 255));
        CAUSE_COLORS.put(StallCause.CONTROL_FLUSH, new Color(150, 210, 255));
        CAUSE_COLORS.put(StallCause.STRUCTURAL, new Color(190, 190, 190));
    }

    public PipelineDiagramPanel() {
        super(new BorderLayout(4, 4));
        transitionTimer = new javax.swing.Timer(30, event -> {
            transitionProgress = Math.min(1.0, transitionProgress + 0.18);
            stageStrip.setCycle(selectedCycle, transitionProgress);
            if (transitionProgress >= 1.0) ((javax.swing.Timer) event.getSource()).stop();
        });
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setRowHeight(24);
        table.setDefaultRenderer(Object.class, new DiagramCellRenderer());
        table.setToolTipText("");
        table.setShowGrid(true);
        table.setGridColor(new Color(215, 220, 228));
        table.getColumnModel().getColumn(0).setPreferredWidth(320);
        table.getColumnModel().getColumn(0).setMinWidth(280);
        table.getTableHeader().setReorderingAllowed(false);
        table.addMouseMotionListener(new java.awt.event.MouseMotionAdapter() {
            @Override public void mouseMoved(java.awt.event.MouseEvent event) {
                Point point = event.getPoint();
                int row = table.rowAtPoint(point);
                int column = table.columnAtPoint(point);
                if (row >= 0 && column > 0) table.setToolTipText(model.tooltip(row, column - 1));
                else table.setToolTipText(null);
            }
        });

        playbackTimer = new javax.swing.Timer(180, event -> stepForward());
        JPanel playback = new JPanel();
        JButton restart = new JButton("Restart");
        JButton back = new JButton("Step back");
        JButton forward = new JButton("Step forward");
        restart.addActionListener(event -> { stopPlayback(); setCycle(0); });
        back.addActionListener(event -> { stopPlayback(); setCycle(selectedCycle - 1); });
        play.addActionListener(event -> togglePlayback());
        forward.addActionListener(event -> { stopPlayback(); stepForward(); });
        speedSlider.setToolTipText("Playback speed");
        speedSlider.addChangeListener(event -> playbackTimer.setDelay(Math.max(45, 360 - speedSlider.getValue())));
        animations.addActionListener(event -> {
            if (!animations.isSelected()) { stopPlayback(); setCycle(selectedCycle); }
        });
        playback.add(restart); playback.add(back); playback.add(play); playback.add(forward);
        playback.add(new JLabel("Speed")); playback.add(speedSlider); playback.add(animations);
        playback.add(new JLabel("Cycle")); playback.add(cycleScrubber);

        cycleScrubber.addChangeListener(event -> {
            if (cycleScrubber.getValueIsAdjusting()) stopPlayback();
            else setCycle(cycleScrubber.getValue());
        });
        JPanel range = new JPanel();
        range.add(new JLabel("Cycle window:"));
        range.add(startSpinner);
        range.add(new JLabel("to"));
        range.add(endSpinner);
        JButton apply = new JButton("Show");
        apply.addActionListener(new ActionListener() { public void actionPerformed(ActionEvent event) { applyRange(); } });
        range.add(apply);
        range.add(rangeLabel);
        JPanel top = new JPanel(new BorderLayout());
        top.add(stageStrip, BorderLayout.NORTH);
        top.add(playback, BorderLayout.CENTER);
        top.add(callout, BorderLayout.SOUTH);
        add(top, BorderLayout.NORTH);
        add(new JScrollPane(table), BorderLayout.CENTER);
        add(legend(), BorderLayout.SOUTH);
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(javax.swing.KeyStroke.getKeyStroke("SPACE"), "playPause");
        getActionMap().put("playPause", new javax.swing.AbstractAction() { public void actionPerformed(java.awt.event.ActionEvent event) {
            togglePlayback();
        }});
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(javax.swing.KeyStroke.getKeyStroke("LEFT"), "stepBack");
        getActionMap().put("stepBack", new javax.swing.AbstractAction() { public void actionPerformed(java.awt.event.ActionEvent event) {
            stopPlayback();
            setCycle(selectedCycle - 1);
        }});
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(javax.swing.KeyStroke.getKeyStroke("RIGHT"), "stepForward");
        getActionMap().put("stepForward", new javax.swing.AbstractAction() { public void actionPerformed(java.awt.event.ActionEvent event) {
            stopPlayback();
            stepForward();
        }});
    }

    public void setData(DynamicTraceRecorder.TraceResult trace, PipelineSchedule schedule) {
        stopPlayback();
        this.trace = trace;
        this.schedule = schedule;
        selectedCycle = 0;
        cycleScrubber.setMaximum(Math.max(0, (schedule == null ? 1 : schedule.totalCycles()) - 1));
        cycleScrubber.setValue(0);
        stageStrip.setData(trace, schedule);
        stageStrip.setTheme(theme);
        updateCallout();
        int cycles = schedule == null ? 1 : Math.max(1, schedule.totalCycles());
        startSpinner.setValue(1);
        endSpinner.setValue(Math.min(cycles, 80));
        startSpinner.setModel(new SpinnerNumberModel(1, 1, cycles, 1));
        endSpinner.setModel(new SpinnerNumberModel(Math.min(cycles, 80), 1, cycles, 1));
        model.setWindow(0, Math.min(cycles, 80));
        applyRange();
    }

    public void reset() {
        stopPlayback();
        trace = null;
        schedule = null;
        model.setWindow(0, 0);
        cycleScrubber.setMaximum(0); cycleScrubber.setValue(0); stageStrip.setData(null, null); callout.setText(" ");
    }

    public int getSelectedCycle() { return selectedCycle; }
    public int getCycleMinimum() { return 0; }
    public int getCycleMaximum() { return cycleScrubber.getMaximum(); }
    public void setTheme(Theme theme) { this.theme = theme == null ? Theme.light() : theme; stageStrip.setTheme(this.theme); repaint(); }
    public void stopAnimations() { stopPlayback(); transitionTimer.stop(); }
    public JButton getPlayPauseButton() { return play; }
    public boolean isPlaying() { return playbackTimer.isRunning(); }
    public void stopPlayback() {
        playbackTimer.stop();
        play.setText("Play");
    }
    public void startPlayback() {
        if (schedule == null || schedule.totalCycles() <= 1) return;
        if (selectedCycle >= schedule.totalCycles() - 1) {
            setCycle(0);
        }
        play.setText("Pause");
        playbackTimer.start();
    }
    public void togglePlayback() {
        if (playbackTimer.isRunning()) {
            stopPlayback();
        } else {
            startPlayback();
        }
    }
    private void stepForward() {
        if (schedule == null) return;
        if (selectedCycle >= schedule.totalCycles() - 1) {
            stopPlayback();
            return;
        }
        setCycle(selectedCycle + 1);
        if (selectedCycle >= schedule.totalCycles() - 1) {
            stopPlayback();
        }
    }
    public void setCycle(int cycle) {
        int next = PipelineStory.clampCycle(cycle, schedule);
        selectedCycle = next;
        transitionProgress = animations.isSelected() ? 0.0 : 1.0;
        cycleScrubber.setValue(selectedCycle);
        stageStrip.setCycle(selectedCycle, transitionProgress);
        if (animations.isSelected()) transitionTimer.restart(); else transitionTimer.stop();
        updateCallout();
        if (schedule != null && table.getColumnCount() > selectedCycle + 1) {
            table.scrollRectToVisible(table.getCellRect(0, selectedCycle + 1, true));
        }
    }
    private void updateCallout() {
        String text = PipelineStory.callout(trace, schedule, selectedCycle);
        callout.setText(text.isEmpty() ? " " : "<html><b>Story:</b> " + text + "</html>");
        callout.setToolTipText(text.isEmpty() ? null : text);
    }

    private void applyRange() {
        if (schedule == null) return;
        int first = ((Integer) startSpinner.getValue()).intValue();
        int last = ((Integer) endSpinner.getValue()).intValue();
        if (last < first) last = first;
        last = Math.min(last, schedule.totalCycles());
        endSpinner.setValue(last);
        model.setWindow(first - 1, last);
        rangeLabel.setText("Cycles " + first + "-" + last + " of " + schedule.totalCycles());
    }

    private JPanel legend() {
        JPanel panel = new JPanel(new GridLayout(1, 0, 8, 2));
        panel.setBorder(BorderFactory.createTitledBorder("Bubble legend"));
        for (StallCause cause : StallCause.values()) {
            JLabel label = new JLabel(cause.toString(), SwingConstants.CENTER);
            label.setOpaque(true);
            label.setBackground(CAUSE_COLORS.get(cause));
            panel.add(label);
        }
        return panel;
    }

    private final class DiagramTableModel extends AbstractTableModel {
        private int firstCycle;
        private int lastCycle;
        void setWindow(int first, int last) { firstCycle = first; lastCycle = last; fireTableStructureChanged(); }
        @Override public int getRowCount() { return trace == null ? 0 : trace.entries.size(); }
        @Override public int getColumnCount() { return 1 + Math.max(0, lastCycle - firstCycle); }
        @Override public String getColumnName(int column) { return column == 0 ? "Instruction" : "C" + (firstCycle + column); }
        @Override public Object getValueAt(int row, int column) {
            if (column == 0) return instructionText(row);
            return stageText(row, firstCycle + column - 1);
        }
        String instructionText(int row) {
            ProgramStatement statement = trace.entries.get(row).statement;
            return (row + 1) + ": " + (statement == null ? "<unknown>" : statement.getPrintableBasicAssemblyStatement());
        }
        String stageText(int row, int cycle) {
            PipelineStage stage = schedule.stageAt(row, cycle);
            return stage == PipelineStage.BUBBLE ? "\u00b7" : stage.toString();
        }
        String tooltip(int row, int displayedCycle) {
            int cycle = firstCycle + displayedCycle;
            PipelineSchedule.Cell bubble = bubbleFor(row, cycle);
            if (bubble == null || bubble.cause == null) return instructionText(row) + "; cycle " + (cycle + 1);
            String producer = bubble.producerIndex >= 0 ? instructionText(bubble.producerIndex) : "pipeline control";
            String consumer = bubble.consumerIndex >= 0 ? instructionText(bubble.consumerIndex) : instructionText(row);
            return "<html>" + bubble.cause + ": " + producer + "; " + consumer +
                    "<br>one " + causeWords(bubble.cause) + " bubble</html>";
        }
        private PipelineSchedule.Cell bubbleFor(int row, int cycle) {
            for (PipelineStage stage : PipelineStage.values()) {
                if (stage == PipelineStage.BUBBLE) continue;
                PipelineSchedule.Cell cell = schedule.cell(cycle, stage);
                if (cell.isBubble() && cell.cause != null &&
                        (cell.consumerIndex == row || cell.consumerIndex < 0)) return cell;
            }
            return null;
        }
        private String causeWords(StallCause cause) {
            switch (cause) {
                case LOAD_USE: return "load-use";
                case RAW_NO_FORWARD: return "RAW/no-forwarding";
                case BRANCH_OPERAND: return "branch-operand";
                case CONTROL_FLUSH: return "control-flush";
                default: return "structural";
            }
        }
    }

    private final class DiagramCellRenderer extends DefaultTableCellRenderer {
        @Override public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                boolean focused, int row, int column) {
            Component component = super.getTableCellRendererComponent(table, value, selected, focused, row, column);
            component.setFont(component.getFont().deriveFont(column == 0 ? java.awt.Font.PLAIN : java.awt.Font.BOLD));
            ((JLabel) component).setHorizontalAlignment(column == 0 ? SwingConstants.LEFT : SwingConstants.CENTER);
            if (column == 0 || schedule == null || value == null) component.setBackground(Color.WHITE);
            else {
                int cycle = model.firstCycle + column - 1;
                PipelineStage stage = schedule.stageAt(row, cycle);
                PipelineSchedule.Cell bubble = model.bubbleFor(row, cycle);
                component.setBackground(stage == PipelineStage.BUBBLE && bubble != null && bubble.cause != null
                        ? CAUSE_COLORS.get(bubble.cause) : (stage == PipelineStage.BUBBLE ? new Color(248, 248, 248) : new Color(220, 238, 250)));
            }
            return component;
        }
    }
}
