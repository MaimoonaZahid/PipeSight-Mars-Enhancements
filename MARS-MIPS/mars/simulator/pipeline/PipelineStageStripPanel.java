package mars.simulator.pipeline;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;

import javax.swing.JPanel;

import mars.ProgramStatement;
import mars.simulator.pipeline.model.PipelineSchedule;
import mars.simulator.pipeline.model.PipelineStage;
import mars.simulator.pipeline.model.StallCause;

/** Schedule-driven five-stage strip used as the visual centerpiece. */
public final class PipelineStageStripPanel extends JPanel {
    private static final String[] NAMES = {"IF", "ID", "EX", "MEM", "WB"};
    private DynamicTraceRecorder.TraceResult trace;
    private PipelineSchedule schedule;
    private int cycle;
    private double progress = 1.0;
    private Theme theme = Theme.light();

    public PipelineStageStripPanel() {
        setPreferredSize(new Dimension(820, 128));
        setToolTipText("Pipeline stage strip");
    }

    public void setData(DynamicTraceRecorder.TraceResult trace, PipelineSchedule schedule) {
        this.trace = trace; this.schedule = schedule;
        cycle = 0; progress = 1.0; repaint();
    }

    public void setCycle(int cycle, double progress) {
        this.cycle = PipelineStory.clampCycle(cycle, schedule);
        this.progress = Math.max(0.0, Math.min(1.0, progress));
        repaint();
    }

    public void setTheme(Theme theme) { this.theme = theme == null ? Theme.light() : theme; repaint(); }

    @Override protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        Graphics2D g = (Graphics2D) graphics.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(theme.background); g.fillRect(0, 0, getWidth(), getHeight());
        int margin = 14, gap = 10, boxWidth = Math.max(92, (getWidth() - margin * 2 - gap * 4) / 5);
        int boxHeight = 72, y = 28;
        for (int stage = 0; stage < 5; stage++) {
            int x = margin + stage * (boxWidth + gap);
            g.setColor(theme.surface); g.fillRoundRect(x, y, boxWidth, boxHeight, 16, 16);
            g.setColor(theme.stages[stage]); g.fillRoundRect(x, y, boxWidth, 25, 16, 16);
            g.setColor(theme.text); g.setFont(theme.heading(getFont())); g.drawString(NAMES[stage], x + 10, y + 17);
            g.setColor(theme.grid); g.drawRoundRect(x, y, boxWidth, boxHeight, 16, 16);
            drawCard(g, x, y, boxWidth, boxHeight, stage);
        }
        g.setColor(theme.mutedText); g.setFont(theme.body(getFont()));
        g.drawString(schedule == null ? "No cycle selected" : "Cycle " + (cycle + 1) + " of " + schedule.totalCycles(),
                margin, 18);
        g.dispose();
    }

    private void drawCard(Graphics2D g, int x, int y, int width, int height, int stage) {
        if (schedule == null || trace == null || schedule.totalCycles() == 0) return;
        PipelineSchedule.Cell cell = schedule.cell(cycle, PipelineStage.values()[stage]);
        int cardX = x + 7, cardY = y + 35, cardW = width - 14, cardH = 27;
        if (cell.isBubble()) {
            if (cell.cause == null) return;
            g.setColor(theme.cause(cell.cause));
            g.setStroke(new BasicStroke(2f));
            g.drawRoundRect(cardX, cardY, cardW, cardH, 12, 12);
            g.setFont(theme.body(getFont())); g.drawString(shortCause(cell.cause), cardX + 8, cardY + 18);
            return;
        }
        String text = trace.entries.get(cell.instructionIndex).statement.getPrintableBasicAssemblyStatement();
        if (text.length() > 22) text = text.substring(0, 21) + "...";
        double offset = PipelineStory.cardPosition(cell.instructionIndex, PipelineStage.values()[stage],
                cycle, progress, schedule) - stage;
        int animatedX = (int) Math.round(cardX + offset * (width + 10) * 0.18);
        g.setColor(theme.stages[stage]);
        g.fillRoundRect(animatedX, cardY, cardW, cardH, 12, 12);
        g.setColor(Color.WHITE); g.setFont(theme.body(getFont()));
        g.drawString(text, animatedX + 7, cardY + 18);
    }

    private static String shortCause(StallCause cause) {
        switch (cause) {
            case LOAD_USE: return "LU";
            case RAW_NO_FORWARD: return "RAW";
            case CONTROL_FLUSH: return "FLUSH";
            case BRANCH_OPERAND: return "BR";
            default: return "STALL";
        }
    }
}
