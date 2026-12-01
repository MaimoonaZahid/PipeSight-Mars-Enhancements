package mars.simulator.pipeline;

import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import mars.MIPSprogram;
import java.util.*;

/**
 * GUI panel to display pipeline analysis results and animate cycle-by-cycle snapshots.
 */
/** @deprecated Use {@link ResearchPipelinePane}. */
@Deprecated
public class PipelinePane extends JPanel {
    private JTextArea area;
    private PipelineVisualPanel visual;
    private java.util.List<String> snapshots = Collections.emptyList();
    private int currentIndex = 0;
    private javax.swing.Timer playTimer;
    private JLabel statusLabel;
    private JButton resetButton;
    

    public PipelinePane() {
        super(new BorderLayout());
        area = new JTextArea(20,60);
        area.setEditable(false);
        area.setLineWrap(false);
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 16));
        visual = new PipelineVisualPanel();
        // Show pipeline boxes above and the textual "slide" below
        // Create a panel for the bottom area with a heading so users know its purpose
        JLabel bottomHeading = new JLabel("Pipeline Snapshot Details");
        bottomHeading.setFont(new Font("SansSerif", Font.BOLD, 15));
        bottomHeading.setBorder(BorderFactory.createEmptyBorder(8,12,6,8));
        bottomHeading.setForeground(new Color(45,65,90));
        // short subtitle to explain the purpose
        JLabel sub = new JLabel("Shows cycle-by-cycle stage placement, hazards, forwarded registers, and stalls. Hover items for details.");
        sub.setFont(new Font("SansSerif", Font.PLAIN, 13));
        sub.setBorder(BorderFactory.createEmptyBorder(0,12,8,8));
        sub.setForeground(new Color(90,100,110));
        bottomHeading.setToolTipText("Title: pipeline snapshot details. Click Analyze to generate snapshots.");
        sub.setToolTipText("This area displays the textual snapshot for the currently selected cycle.");
        area.setToolTipText("Use Play/Step to animate cycles; forwarding/stalls are highlighted visually.");
        JPanel bottomPanel = new JPanel(new BorderLayout());
        JPanel heading = new JPanel(new BorderLayout()); heading.setOpaque(false);
        heading.add(bottomHeading, BorderLayout.NORTH); heading.add(sub, BorderLayout.SOUTH);
        bottomPanel.add(heading, BorderLayout.NORTH);
        bottomPanel.add(new JScrollPane(area), BorderLayout.CENTER);
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, visual, bottomPanel);
        split.setResizeWeight(0.65);
        add(split, BorderLayout.CENTER);
        statusLabel = new JLabel("Ready");
        statusLabel.setFont(new Font("SansSerif", Font.BOLD, 14));
        statusLabel.setBorder(BorderFactory.createEmptyBorder(6,8,6,8));
        add(statusLabel, BorderLayout.NORTH);
        // give text area a subtle background and border to resemble a slide
        area.setBackground(new Color(250,250,252));
        area.setBorder(BorderFactory.createEmptyBorder(12,12,12,12));
        playTimer = new javax.swing.Timer(500, new ActionListener() {
            public void actionPerformed(ActionEvent e) { stepNext(); }
        });
        resetButton = new JButton("Reset");
        resetButton.addActionListener(new ActionListener() { public void actionPerformed(ActionEvent e) { reset(); } });
    }

    public void loadAnalysis(PipelineSimulator.Result res) {
        if (res == null) {
            snapshots = Collections.emptyList();
            area.setText("No program assembled.");
            statusLabel.setText("No analysis");
            visual.reset();
            return;
        }
        snapshots = res.cycleSnapshots;
        currentIndex = 0;
        visual.setResult(res);
        displayCurrent();
        statusLabel.setText(String.format("Cycles: %d  Insts: %d  Stalls: %d  Forwarded: %d  CPI: %.2f",
                res.cycles, res.instructionCount, res.stalls, res.forwarded, res.cpi));
    }

    public void reset() {
        stop();
        snapshots = Collections.emptyList();
        currentIndex = 0;
        area.setText("");
        visual.reset();
        statusLabel.setText("Reset");
    }

    public void analyzeAndLoad(MIPSprogram prog, boolean forwarding) {
        PipelineSimulator.Result res = PipelineAnalyzerTool.analyzeProgram(prog, forwarding);
        loadAnalysis(res);
    }

    public PipelineVisualPanel getVisual() { return visual; }

    public void play(int delayMillis) {
        if (snapshots == null || snapshots.isEmpty()) return;
        playTimer.setDelay(delayMillis);
        if (!playTimer.isRunning()) playTimer.start();
        statusLabel.setText("Playing");
    }

    public void stop() {
        if (playTimer.isRunning()) playTimer.stop();
        statusLabel.setText("Stopped");
    }

    public void stepNext() {
        if (snapshots == null || snapshots.isEmpty()) return;
        if (currentIndex < snapshots.size()-1) currentIndex++;
        displayCurrent();
        visual.setCycle(currentIndex);
        if (currentIndex >= snapshots.size()-1) stop();
    }

    public void stepPrev() {
        if (snapshots == null || snapshots.isEmpty()) return;
        if (currentIndex > 0) currentIndex--;
        displayCurrent();
        visual.setCycle(currentIndex);
    }

    private void displayCurrent() {
        if (snapshots == null || snapshots.isEmpty()) {
            area.setText("");
            return;
        }
        // Build a cumulative view: show snapshots 1..currentIndex one after another
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i <= currentIndex; i++) {
            sb.append("Snapshot ").append(i+1).append("/").append(snapshots.size()).append("\n\n");
            sb.append(snapshots.get(i)).append("\n\n");
        }
        area.setText(sb.toString());
        // scroll to the most recent snapshot so the new entry is visible
        area.setCaretPosition(area.getDocument().getLength());
        visual.setCycle(currentIndex);
    }
}
