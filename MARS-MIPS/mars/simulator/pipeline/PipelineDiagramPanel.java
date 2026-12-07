package mars.simulator.pipeline;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.RenderingHints;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.Icon;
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
import javax.swing.table.JTableHeader;

import mars.ProgramStatement;
import mars.simulator.pipeline.model.PipelineSchedule;
import mars.simulator.pipeline.model.PipelineStage;
import mars.simulator.pipeline.model.StallCause;

/** Standard instruction-row/cycle-column pipeline diagram with a bounded cycle window. */
public final class PipelineDiagramPanel extends JPanel {
    private final DiagramTableModel model = new DiagramTableModel();
    private final JTable table = new JTable(model);
    private final JScrollPane tableScroll = new JScrollPane(table);
    private final PipelineStageStripPanel stageStrip = new PipelineStageStripPanel();
    private final JSlider cycleScrubber = new JSlider(0, 0, 0);
    private final JSlider speedSlider = new JSlider(25, 400, 100);
    private final JCheckBox animations = new JCheckBox("Animate", true);
    private final JLabel callout = new JLabel(" ");
    private final JLabel calloutDot = new JLabel("\u25cf");
    private final JLabel speedLabel = new JLabel("Speed");
    private final JLabel cycleLabel = new JLabel("Cycle");
    private final JPanel calloutBar = new JPanel(new BorderLayout(8, 0));
    private final JPanel playbackBar = new JPanel(new BorderLayout(8, 0));
    private final JPanel legendBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 14, 3));
    private final JButton restart = new JButton("|<");
    private final JButton back = new JButton("<");
    private final JButton play = new JButton("Play");
    private final JButton forward = new JButton(">");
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

    public PipelineDiagramPanel() {
        super(new BorderLayout(0, 6));
        setBorder(BorderFactory.createEmptyBorder(6, 6, 4, 6));
        transitionTimer = new javax.swing.Timer(30, event -> {
            transitionProgress = Math.min(1.0, transitionProgress + 0.18);
            stageStrip.setCycle(selectedCycle, transitionProgress);
            if (transitionProgress >= 1.0) ((javax.swing.Timer) event.getSource()).stop();
        });

        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setRowHeight(26);
        table.setDefaultRenderer(Object.class, new DiagramCellRenderer());
        table.setToolTipText("");
        table.setShowGrid(true);
        table.setIntercellSpacing(new Dimension(1, 1));
        table.getTableHeader().setReorderingAllowed(false);
        table.getTableHeader().setPreferredSize(new Dimension(0, 26));
        table.getTableHeader().setDefaultRenderer(new HeaderRenderer());
        configureInstructionColumn();

        table.addMouseMotionListener(new java.awt.event.MouseMotionAdapter() {
            @Override public void mouseMoved(MouseEvent event) {
                Point point = event.getPoint();
                int row = table.rowAtPoint(point);
                int column = table.columnAtPoint(point);
                if (row >= 0 && column > 0) table.setToolTipText(model.tooltip(row, column - 1));
                else if (row >= 0 && column == 0) table.setToolTipText(model.instructionText(row));
                else table.setToolTipText(null);
            }
        });
        table.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent event) {
                int column = table.columnAtPoint(event.getPoint());
                if (column > 0 && schedule != null) {
                    stopPlayback();
                    setCycle(model.firstCycle + column - 1);
                }
            }
        });

        playbackTimer = new javax.swing.Timer(180, event -> stepForward());
        restart.setToolTipText("Restart (Cycle 1)");
        back.setToolTipText("Step back (Left arrow)");
        play.setToolTipText("Play / Pause (Space)");
        forward.setToolTipText("Step forward (Right arrow)");
        animations.setToolTipText("Animate stage card transitions");

        restart.addActionListener(event -> { stopPlayback(); setCycle(0); });
        back.addActionListener(event -> { stopPlayback(); setCycle(selectedCycle - 1); });
        play.addActionListener(event -> togglePlayback());
        forward.addActionListener(event -> { stopPlayback(); stepForward(); });
        speedSlider.setToolTipText("Playback speed");
        speedSlider.setPreferredSize(new Dimension(92, 22));
        speedSlider.addChangeListener(event -> playbackTimer.setDelay(Math.max(45, 360 - speedSlider.getValue())));
        animations.addActionListener(event -> {
            if (!animations.isSelected()) { stopPlayback(); setCycle(selectedCycle); }
        });

        cycleScrubber.setToolTipText("Scrub pipeline cycle");
        cycleScrubber.setPreferredSize(new Dimension(170, 22));
        cycleScrubber.addChangeListener(event -> {
            if (cycleScrubber.getValueIsAdjusting()) stopPlayback();
            else setCycle(cycleScrubber.getValue());
        });

        JPanel playbackLeft = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        playbackLeft.setOpaque(false);
        playbackLeft.add(restart);
        playbackLeft.add(back);
        playbackLeft.add(play);
        playbackLeft.add(forward);

        JPanel playbackRight = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 4));
        playbackRight.setOpaque(false);
        playbackRight.add(speedLabel);
        playbackRight.add(speedSlider);
        playbackRight.add(animations);
        playbackRight.add(Box.createHorizontalStrut(4));
        playbackRight.add(cycleLabel);
        playbackRight.add(cycleScrubber);

        playbackBar.add(playbackLeft, BorderLayout.WEST);
        playbackBar.add(playbackRight, BorderLayout.EAST);

        calloutDot.setFont(calloutDot.getFont().deriveFont(Font.BOLD, 11f));
        callout.setFont(callout.getFont().deriveFont(Font.PLAIN, 12f));
        calloutBar.add(calloutDot, BorderLayout.WEST);
        calloutBar.add(callout, BorderLayout.CENTER);
        calloutBar.setPreferredSize(new Dimension(100, 28));

        JPanel range = new JPanel();
        range.add(new JLabel("Cycle window:"));
        range.add(startSpinner);
        range.add(new JLabel("to"));
        range.add(endSpinner);
        JButton apply = new JButton("Show");
        apply.addActionListener(new ActionListener() { public void actionPerformed(ActionEvent event) { applyRange(); } });
        range.add(apply);
        range.add(rangeLabel);

        JPanel controlsAndCallout = new JPanel(new BorderLayout(0, 6));
        controlsAndCallout.setOpaque(false);
        controlsAndCallout.add(playbackBar, BorderLayout.NORTH);
        controlsAndCallout.add(calloutBar, BorderLayout.SOUTH);

        JPanel top = new JPanel(new BorderLayout(0, 4));
        top.setOpaque(false);
        top.add(stageStrip, BorderLayout.NORTH);
        top.add(controlsAndCallout, BorderLayout.SOUTH);

        buildLegend();

        add(top, BorderLayout.NORTH);
        add(tableScroll, BorderLayout.CENTER);
        add(legendBar, BorderLayout.SOUTH);

        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(javax.swing.KeyStroke.getKeyStroke("SPACE"), "playPause");
        getActionMap().put("playPause", new javax.swing.AbstractAction() { public void actionPerformed(ActionEvent event) {
            togglePlayback();
        }});
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(javax.swing.KeyStroke.getKeyStroke("LEFT"), "stepBack");
        getActionMap().put("stepBack", new javax.swing.AbstractAction() { public void actionPerformed(ActionEvent event) {
            stopPlayback();
            setCycle(selectedCycle - 1);
        }});
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(javax.swing.KeyStroke.getKeyStroke("RIGHT"), "stepForward");
        getActionMap().put("stepForward", new javax.swing.AbstractAction() { public void actionPerformed(ActionEvent event) {
            stopPlayback();
            stepForward();
        }});
        applyThemeToChildren();
        updateCallout();
    }

    private void configureInstructionColumn() {
        if (table.getColumnModel().getColumnCount() > 0) {
            table.getColumnModel().getColumn(0).setPreferredWidth(235);
            table.getColumnModel().getColumn(0).setMinWidth(180);
        }
        for (int c = 1; c < table.getColumnModel().getColumnCount(); c++) {
            table.getColumnModel().getColumn(c).setPreferredWidth(42);
            table.getColumnModel().getColumn(c).setMinWidth(36);
        }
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
        configureInstructionColumn();
    }

    public void reset() {
        stopPlayback();
        trace = null;
        schedule = null;
        selectedCycle = 0;
        model.setWindow(0, 0);
        configureInstructionColumn();
        cycleScrubber.setMaximum(0);
        cycleScrubber.setValue(0);
        stageStrip.setData(null, null);
        updateCallout();
    }

    public int getSelectedCycle() { return selectedCycle; }
    public int getCycleMinimum() { return 0; }
    public int getCycleMaximum() { return cycleScrubber.getMaximum(); }

    public void setTheme(Theme theme) {
        this.theme = theme == null ? Theme.light() : theme;
        stageStrip.setTheme(this.theme);
        applyThemeToChildren();
        updateCallout();
        repaint();
    }

    private void applyThemeToChildren() {
        setBackground(theme.background);
        playbackBar.setBackground(theme.surface);
        playbackBar.setBorder(theme.cardBorder(2, 6, 2, 6));
        theme.styleButton(restart, false);
        theme.styleButton(back, false);
        theme.styleButton(play, true);
        Dimension playPauseSize = play.getPreferredSize();
        int pauseWidth = play.getFontMetrics(play.getFont()).stringWidth("Pause")
                + play.getInsets().left + play.getInsets().right;
        play.setPreferredSize(new Dimension(Math.max(playPauseSize.width, pauseWidth), playPauseSize.height));
        theme.styleButton(forward, false);
        speedSlider.setBackground(theme.surface);
        cycleScrubber.setBackground(theme.surface);
        animations.setBackground(theme.surface);
        animations.setForeground(theme.text);
        speedLabel.setForeground(theme.mutedText);
        cycleLabel.setForeground(theme.mutedText);

        calloutBar.setBackground(theme.surfaceAlt);
        calloutBar.setBorder(theme.cardBorder(4, 10, 4, 10));

        table.setBackground(theme.surface);
        table.setForeground(theme.text);
        table.setGridColor(theme.grid);
        table.getTableHeader().setBackground(theme.surfaceAlt);
        table.getTableHeader().setForeground(theme.text);
        tableScroll.setBorder(theme.cardBorder());
        tableScroll.getViewport().setBackground(theme.surface);

        legendBar.setBackground(theme.surface);
        legendBar.setBorder(theme.cardBorder(3, 8, 3, 8));
        buildLegend();
    }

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
        table.getTableHeader().repaint();
        table.repaint();
    }

    private void updateCallout() {
        String text = PipelineStory.callout(trace, schedule, selectedCycle);
        if (schedule == null || trace == null) {
            calloutDot.setForeground(theme.mutedText);
            callout.setForeground(theme.mutedText);
            callout.setText("Run Analyze or load a sample to step through cycles.");
            callout.setToolTipText(null);
        } else if (text.isEmpty()) {
            calloutDot.setForeground(new Color(34, 197, 94));
            callout.setForeground(theme.mutedText);
            callout.setText("Cycle " + (selectedCycle + 1) + ": steady pipeline flow (no stalls).");
            callout.setToolTipText(null);
        } else {
            StallCause activeCause = activeCause(selectedCycle);
            calloutDot.setForeground(activeCause != null ? theme.cause(activeCause) : theme.accent);
            callout.setForeground(theme.text);
            callout.setText(text);
            callout.setToolTipText(text);
        }
    }

    private StallCause activeCause(int cycle) {
        if (schedule == null || schedule.totalCycles() == 0) return null;
        int safe = PipelineStory.clampCycle(cycle, schedule);
        for (int s = 0; s < 5; s++) {
            PipelineSchedule.Cell cell = schedule.cell(safe, PipelineStage.values()[s]);
            if (cell.cause != null) return cell.cause;
        }
        return null;
    }

    private void applyRange() {
        if (schedule == null) return;
        int first = ((Integer) startSpinner.getValue()).intValue();
        int last = ((Integer) endSpinner.getValue()).intValue();
        if (last < first) last = first;
        last = Math.min(last, schedule.totalCycles());
        endSpinner.setValue(last);
        model.setWindow(first - 1, last);
        configureInstructionColumn();
        rangeLabel.setText("Cycles " + first + "-" + last + " of " + schedule.totalCycles());
    }

    private void buildLegend() {
        legendBar.removeAll();
        JLabel title = new JLabel("Bubbles:");
        title.setFont(theme.small(title.getFont()).deriveFont(Font.BOLD));
        title.setForeground(theme.mutedText);
        legendBar.add(title);
        for (StallCause cause : StallCause.values()) {
            final Color swatchColor = theme.cause(cause);
            JLabel item = new JLabel(Theme.causeShortName(cause));
            item.setFont(theme.small(item.getFont()));
            item.setForeground(theme.text);
            item.setIcon(new SwatchIcon(swatchColor));
            item.setIconTextGap(5);
            item.setToolTipText(cause.name());
            legendBar.add(item);
        }
        legendBar.revalidate();
        legendBar.repaint();
    }

    private static final class SwatchIcon implements Icon {
        private final Color color;
        SwatchIcon(Color color) { this.color = color; }
        @Override public int getIconWidth() { return 10; }
        @Override public int getIconHeight() { return 10; }
        @Override public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(color);
            g2.fillRoundRect(x, y, 10, 10, 4, 4);
            g2.dispose();
        }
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
            if (stage == PipelineStage.BUBBLE && ghostText(bubbleFor(row, cycle)) != null) return "\u00d7";   // squashed wrong-path fetch
            return stage == PipelineStage.BUBBLE ? "\u00b7" : stage.toString();
        }
        /** Disassembly of the wrong-path instruction squashed in this flush bubble, or null. */
        String ghostText(PipelineSchedule.Cell bubble) {
            if (bubble == null || bubble.ghostPc == null) return null;
            ProgramStatement statement = trace.statementAt(bubble.ghostPc.intValue());
            return statement == null ? null : statement.getPrintableBasicAssemblyStatement().trim();
        }
        String tooltip(int row, int displayedCycle) {
            int cycle = firstCycle + displayedCycle;
            StallCause held = heldCause(row, cycle);
            if (held != null) return "<html><b>" + Theme.causeShortName(held) + "</b><br>" + instructionText(row)
                    + " holds the pipeline</html>";
            PipelineSchedule.Cell bubble = bubbleFor(row, cycle);
            if (bubble == null || bubble.cause == null) return instructionText(row) + " \u00b7 Cycle " + (cycle + 1);
            String producer = bubble.producerIndex >= 0 ? instructionText(bubble.producerIndex) : "pipeline control";
            String consumer = bubble.consumerIndex >= 0 ? instructionText(bubble.consumerIndex) : instructionText(row);
            String ghost = ghostText(bubble);
            return "<html><b>" + Theme.causeShortName(bubble.cause) + "</b><br>" + producer + " \u2192 " + consumer
                    + (ghost == null ? "" : "<br>Squashed wrong-path fetch: <tt>" + ghost.replace("<", "&lt;") + "</tt>") + "</html>";
        }
        /** The cause for which instruction {@code row} is being held in its stage this cycle, or null. */
        StallCause heldCause(int row, int cycle) {
            for (PipelineStage stage : PipelineStage.values()) {
                if (stage == PipelineStage.BUBBLE) continue;
                PipelineSchedule.Cell cell = schedule.cell(cycle, stage);
                if (cell.instructionIndex == row && cell.cause != null) return cell.cause;
            }
            return null;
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
    }

    private final class HeaderRenderer extends DefaultTableCellRenderer {
        @Override public Component getTableCellRendererComponent(JTable tbl, Object value, boolean selected,
                boolean focused, int row, int column) {
            JLabel lbl = (JLabel) super.getTableCellRendererComponent(tbl, value, selected, focused, row, column);
            boolean activeCycle = schedule != null && column > 0 && (model.firstCycle + column - 1) == selectedCycle;
            lbl.setHorizontalAlignment(column == 0 ? SwingConstants.LEFT : SwingConstants.CENTER);
            lbl.setFont(theme.small(lbl.getFont()).deriveFont(Font.BOLD));
            lbl.setBorder(BorderFactory.createMatteBorder(0, 0, activeCycle ? 2 : 1, 1,
                    activeCycle ? theme.accent : theme.grid));
            lbl.setBackground(activeCycle ? theme.accentSurface : theme.surfaceAlt);
            lbl.setForeground(activeCycle ? theme.accent : theme.text);
            if (column == 0) lbl.setBorder(BorderFactory.createCompoundBorder(
                    lbl.getBorder(), BorderFactory.createEmptyBorder(0, 8, 0, 4)));
            return lbl;
        }
    }

    private final class DiagramCellRenderer extends DefaultTableCellRenderer {
        @Override public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                boolean focused, int row, int column) {
            JLabel component = (JLabel) super.getTableCellRendererComponent(table, value, selected, focused, row, column);
            boolean activeCycle = schedule != null && column > 0 && (model.firstCycle + column - 1) == selectedCycle;
            Color rowBase = (row % 2 == 0) ? theme.surface : theme.surfaceAlt;

            if (column == 0) {
                component.setFont(theme.mono(component.getFont(), false, 11.5f));
                component.setHorizontalAlignment(SwingConstants.LEFT);
                component.setBackground(selected ? theme.selection : rowBase);
                component.setForeground(theme.text);
                component.setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 6));
                return component;
            }

            component.setHorizontalAlignment(SwingConstants.CENTER);
            component.setBorder(activeCycle
                    ? BorderFactory.createMatteBorder(0, 1, 0, 1, theme.accent)
                    : null);

            if (schedule == null || value == null) {
                component.setBackground(rowBase);
                component.setForeground(theme.mutedText);
                return component;
            }

            int cycle = model.firstCycle + column - 1;
            PipelineStage stage = schedule.stageAt(row, cycle);
            PipelineSchedule.Cell bubble = model.bubbleFor(row, cycle);

            if (stage == PipelineStage.BUBBLE && bubble != null && bubble.cause != null) {
                component.setFont(theme.small(component.getFont()).deriveFont(Font.BOLD));
                component.setBackground(theme.causeTint(bubble.cause));
                component.setForeground(theme.cause(bubble.cause));
            } else if (stage == PipelineStage.BUBBLE) {
                component.setFont(theme.small(component.getFont()));
                component.setBackground(activeCycle ? Theme.blend(rowBase, theme.accent, 0.08) : rowBase);
                component.setForeground(theme.mutedText);
            } else {
                component.setFont(theme.small(component.getFont()).deriveFont(Font.BOLD));
                StallCause held = model.heldCause(row, cycle);
                Color stageBg = held != null ? theme.causeTint(held) : theme.stageTint(stage.ordinal());
                component.setBackground(activeCycle ? Theme.blend(stageBg, theme.accent, 0.14) : stageBg);
                component.setForeground(held != null ? theme.cause(held) : theme.text);
            }
            return component;
        }
    }
}
