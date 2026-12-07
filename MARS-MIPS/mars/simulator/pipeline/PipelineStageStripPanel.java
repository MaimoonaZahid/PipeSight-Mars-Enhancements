package mars.simulator.pipeline;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.RoundRectangle2D;

import javax.swing.JPanel;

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
        setPreferredSize(new Dimension(820, 114));
        setMinimumSize(new Dimension(520, 108));
        setToolTipText("Active instruction in each pipeline stage for the selected cycle");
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

        g.setColor(theme.background);
        g.fillRect(0, 0, getWidth(), getHeight());

        int margin = 10;
        int gap = 16;
        int boxWidth = Math.max(92, (getWidth() - margin * 2 - gap * 4) / 5);
        int boxHeight = 72;
        int y = 30;

        // Cycle pill header
        String cycleText = schedule == null || schedule.totalCycles() == 0
                ? "Cycle —"
                : "Cycle " + (cycle + 1) + " / " + schedule.totalCycles();
        Font badgeFont = theme.body(getFont()).deriveFont(Font.BOLD, 11.5f);
        g.setFont(badgeFont);
        FontMetrics bfm = g.getFontMetrics();
        int badgeW = bfm.stringWidth(cycleText) + 18;
        g.setColor(theme.surface);
        g.fillRoundRect(margin, 5, badgeW, 20, 10, 10);
        g.setColor(theme.border);
        g.drawRoundRect(margin, 5, badgeW, 20, 10, 10);
        g.setColor(theme.text);
        g.drawString(cycleText, margin + 9, 19);

        for (int stage = 0; stage < 5; stage++) {
            int x = margin + stage * (boxWidth + gap);
            RoundRectangle2D cardShape = new RoundRectangle2D.Double(x, y, boxWidth, boxHeight, 12, 12);

            g.setColor(theme.surface);
            g.fill(cardShape);

            // Clipped top header band so top corners are rounded and bottom edge is crisp
            Shape oldClip = g.getClip();
            g.clip(cardShape);
            g.setColor(theme.stages[stage]);
            g.fillRect(x, y, boxWidth, 24);
            g.setClip(oldClip);

            g.setColor(Color.WHITE);
            g.setFont(theme.heading(getFont()).deriveFont(Font.BOLD, 12f));
            g.drawString(NAMES[stage], x + 10, y + 16);

            g.setColor(theme.border);
            g.setStroke(new BasicStroke(1f));
            g.draw(cardShape);

            Shape cardClip = g.getClip();
            g.clip(cardShape);
            drawCard(g, x, y, boxWidth, stage);
            g.setClip(cardClip);

            // Subtle chevron connector between stages
            if (stage < 4) {
                int ax = x + boxWidth + gap / 2;
                int ay = y + boxHeight / 2 + 4;
                g.setColor(theme.mutedText);
                g.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.drawLine(ax - 3, ay - 4, ax + 2, ay);
                g.drawLine(ax + 2, ay, ax - 3, ay + 4);
            }
        }
        g.dispose();
    }

    private void drawCard(Graphics2D g, int x, int y, int width, int stage) {
        int cardX = x + 8, cardY = y + 32, cardW = width - 16, cardH = 30;
        if (schedule == null || trace == null || schedule.totalCycles() == 0) {
            g.setColor(theme.mutedText);
            g.setFont(theme.small(getFont()));
            g.drawString("—", cardX + 6, cardY + 19);
            return;
        }
        PipelineSchedule.Cell cell = schedule.cell(cycle, PipelineStage.values()[stage]);
        if (cell.isBubble()) {
            if (cell.cause == null) {
                g.setColor(theme.mutedText);
                g.setFont(theme.small(getFont()));
                g.drawString("idle", cardX + 6, cardY + 19);
                return;
            }
            g.setColor(theme.causeTint(cell.cause));
            g.fillRoundRect(cardX, cardY, cardW, cardH, 8, 8);
            g.setColor(theme.cause(cell.cause));
            g.setStroke(new BasicStroke(1.5f));
            g.drawRoundRect(cardX, cardY, cardW, cardH, 8, 8);
            g.setFont(theme.body(getFont()).deriveFont(Font.BOLD, 11.5f));
            String label = shortCause(cell.cause);
            FontMetrics fm = g.getFontMetrics();
            int tx = cardX + Math.max(6, (cardW - fm.stringWidth(label)) / 2);
            g.drawString(label, tx, cardY + 19);
            return;
        }
        String text = trace.entries.get(cell.instructionIndex).statement.getPrintableBasicAssemblyStatement();
        double offset = PipelineStory.cardPosition(cell.instructionIndex, PipelineStage.values()[stage],
                cycle, progress, schedule) - stage;
        if (Math.abs(offset) > 1.2) {
            offset = (progress - 1.0) * 0.4;
        }
        int animatedX = (int) Math.round(cardX + offset * (width + 12) * 0.06);
        g.setColor(theme.stages[stage]);
        g.fillRoundRect(animatedX, cardY, cardW, cardH, 8, 8);
        g.setColor(Color.WHITE);
        Font instrFont = theme.mono(getFont(), false, 11.5f);
        g.setFont(instrFont);
        String fitted = fitText(text, g.getFontMetrics(), cardW - 14);
        g.drawString(fitted, animatedX + 7, cardY + 19);
    }

    private static String fitText(String text, FontMetrics fm, int maxWidth) {
        if (fm.stringWidth(text) <= maxWidth) return text;
        String ellipsis = "…";
        int limit = maxWidth - fm.stringWidth(ellipsis);
        int end = text.length();
        while (end > 1 && fm.stringWidth(text.substring(0, end)) > limit) {
            end--;
        }
        return text.substring(0, end) + ellipsis;
    }

    private static String shortCause(StallCause cause) {
        switch (cause) {
            case LOAD_USE: return "LOAD-USE";
            case RAW_NO_FORWARD: return "RAW STALL";
            case CONTROL_FLUSH: return "FLUSH";
            case BRANCH_OPERAND: return "BR STALL";
            case MULTI_CYCLE: return "MULTI-CYCLE";
            case ICACHE_MISS: return "I-MISS";
            case DCACHE_MISS: return "D-MISS";
            case EXCEPTION: return "EXCEPTION";
            case STRUCTURAL: return "STRUCTURAL";
            case TLB_MISS: return "TLB";
            default: return "STALL";
        }
    }
}
