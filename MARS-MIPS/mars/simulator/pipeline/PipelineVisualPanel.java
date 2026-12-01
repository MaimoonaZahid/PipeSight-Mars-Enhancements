package mars.simulator.pipeline;

import javax.swing.*;
import java.awt.*;
import java.util.*;
import mars.ProgramStatement;

/**
 * Simple visualization panel that draws pipeline stage boxes and arrows for hazards.
 */
/** @deprecated Use {@link PipelineDiagramPanel}. */
@Deprecated
public class PipelineVisualPanel extends JPanel {
    private PipelineSimulator.Result result;
    private int cycleIndex = 0;
    private javax.swing.Timer animTimer;
    private int animTick = 0;
    // animation & accessibility flags
    private boolean animateForwarding = true;
    private boolean animateStalls = true;
    private boolean animationEnabled = true;
    private boolean reducedMotion = false;

    private static final String[] STAGE_NAMES = {"IF","ID","EX","MEM","WB"};
    // Unified blue/gray palette for better consistency and accessibility
    private static final Color UNIFIED_STAGE = new Color(70, 120, 170); // steel blue / blue-gray
    private static final Color[] STAGE_COLORS = new Color[] {
        UNIFIED_STAGE,
        UNIFIED_STAGE,
        UNIFIED_STAGE,
        UNIFIED_STAGE,
        UNIFIED_STAGE
    };

    public PipelineVisualPanel() {
        setPreferredSize(new Dimension(520,320));
        animTimer = new javax.swing.Timer(40, e -> {
            animTick++;
            if (animTick > 1000000) animTick = 0;
            repaint();
        });
    }

    public void setAnimateForwarding(boolean on) { this.animateForwarding = on; }
    public void setAnimateStalls(boolean on) { this.animateStalls = on; }
    public void setReducedMotion(boolean on) {
        this.reducedMotion = on;
        if (animTimer != null) {
            if (on) animTimer.stop(); else if (result != null) animTimer.start();
        }
        repaint();
    }

    public void setAnimationDelay(int millis) {
        if (animTimer != null) animTimer.setDelay(Math.max(10, millis));
    }

    public void setAnimationEnabled(boolean on) {
        this.animationEnabled = on;
        if (animTimer == null) return;
        if (on && !reducedMotion) animTimer.start(); else animTimer.stop();
    }

    public void setResult(PipelineSimulator.Result res) {
        this.result = res;
        this.cycleIndex = 0;
        this.animTick = 0;
        if (res != null) animTimer.start();
        repaint();
    }

    public void setCycle(int idx) {
        this.cycleIndex = idx;
        this.animTick = 0;
        repaint();
    }

    public void reset() {
        this.result = null;
        this.cycleIndex = 0;
        this.animTick = 0;
        if (animTimer != null) animTimer.stop();
        repaint();
    }

    private String shortText(ProgramStatement s) {
        if (s == null) return ".";
        String ba = s.getPrintableBasicAssemblyStatement();
        if (ba.length() > 18) return ba.substring(0,18);
        return ba;
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        Graphics2D g2 = (Graphics2D) g;
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int w = getWidth();
        int height = getHeight();
        int margin = 16;
        // background gradient for a modern look
        GradientPaint bg = new GradientPaint(0,0, new Color(245,248,252), 0, height, new Color(232,238,245));
        g2.setPaint(bg);
        g2.fillRect(0,0,w,height);

        int spacing = 14;
        int boxW = Math.max(140, (w - margin*2 - spacing*4) / 5);
        int boxH = 96;
        int y = height/2 - boxH/2 + 16; // nudge lower for header

        // header/title
        g2.setFont(g2.getFont().deriveFont(Font.BOLD,18f));
        String title = "Pipeline Visual Analyzer";
        FontMetrics tfm = g2.getFontMetrics();
        g2.setColor(new Color(40,40,45));
        g2.drawString(title, (w - tfm.stringWidth(title))/2, 28);
        // subtle separator line below header
        g2.setColor(new Color(200,205,210));
        g2.setStroke(new BasicStroke(1f));
        g2.drawLine(16, 34, w-16, 34);

        // draw stage boxes
        int[] centersX = new int[5];
        for (int i=0;i<5;i++) {
            int x = margin + i * (boxW + 8);
            centersX[i] = x + boxW/2;
            // subtle drop shadow
            g2.setColor(new Color(0,0,0,30));
            g2.fillRoundRect(x+2, y+3, boxW, boxH, 10,10);
            // stage background with colored header stripe
            GradientPaint gp = new GradientPaint(x, y, new Color(250,250,254), x, y+boxH, new Color(232,238,250));
            g2.setPaint(gp);
            g2.fillRoundRect(x, y, boxW, boxH, 18,18);
            // header stripe using stage color (flat neon stripe)
            g2.setColor(STAGE_COLORS[i]);
            g2.fillRoundRect(x, y, boxW, 26, 18,18);
            // outline
            g2.setColor(new Color(30,30,40,160));
            g2.setStroke(new BasicStroke(1.2f));
            g2.drawRoundRect(x, y, boxW, boxH, 14,14);
            // stage name
            g2.setFont(g2.getFont().deriveFont(Font.BOLD,15f));
            FontMetrics fm = g2.getFontMetrics();
            // draw a small stage icon circle
            int iconR = 8;
            g2.setColor(new Color(255,255,255,180));
            g2.fillOval(x + 10, y + 6, iconR*2, iconR*2);
            g2.setColor(STAGE_COLORS[i]);
            g2.fillOval(x + 12, y + 8, iconR*2 - 4, iconR*2 - 4);
            int tx = x + 10 + iconR*2 + 8;
            g2.setColor(Color.WHITE);
            g2.drawString(STAGE_NAMES[i], tx, y + 18);
        }

        // draw instructions inside boxes for current cycle
        if (result != null && result.cycleStages != null && result.cycleStages.size() > 0 && cycleIndex < result.cycleStages.size()) {
            ProgramStatement[] ss = result.cycleStages.get(cycleIndex);
            g2.setFont(g2.getFont().deriveFont(Font.BOLD,20f));
            for (int i=0;i<5;i++) {
                int x = margin + i * (boxW + 8);
                String t = shortText(ss[i]);
                FontMetrics fm = g2.getFontMetrics();
                int tx = x + 10;
                int ty = y + boxH/2 + fm.getAscent()/2 - 4;
                Color base = (ss[i] == null) ? Color.DARK_GRAY : STAGE_COLORS[i];
                // subtle rounded background pill
                int padX = 8;
                int textW = Math.min(boxW - 16, fm.stringWidth(t));
                Color pillBg = new Color(base.getRed(), base.getGreen(), base.getBlue(), 68);
                // pill drop shadow
                g2.setColor(new Color(0,0,0,30));
                g2.fillRoundRect(x + 6 + 2, ty - fm.getAscent() + 2, textW + padX, fm.getHeight()+6, 12,12);
                g2.setColor(pillBg);
                g2.fillRoundRect(x + 6, ty - fm.getAscent(), textW + padX, fm.getHeight()+6, 12,12);
                // pill border
                g2.setColor(new Color(255,255,255,80));
                g2.setStroke(new BasicStroke(1.2f));
                g2.drawRoundRect(x + 6, ty - fm.getAscent(), textW + padX, fm.getHeight()+6, 12,12);
                // pulsing / brightening when animation enabled
                if (animationEnabled && (animateForwarding || animateStalls) && !reducedMotion) {
                    float pulse = (float)((Math.sin(animTick*0.14 + i*0.6) + 1.0)/3.0 + 0.6f);
                    Color textColor = new Color(Math.min(255, (int)(base.getRed()*pulse)),
                                                Math.min(255, (int)(base.getGreen()*pulse)),
                                                Math.min(255, (int)(base.getBlue()*pulse)));
                    g2.setColor(textColor);
                } else {
                    g2.setColor(Color.white);
                }
                // clip text if too long
                String drawText = t;
                if (fm.stringWidth(drawText) > textW) {
                    while (fm.stringWidth(drawText + "...") > textW && drawText.length() > 0) drawText = drawText.substring(0, drawText.length()-1);
                    drawText = drawText + "...";
                }
                g2.drawString(drawText, tx, ty);
            }

            // draw hazard arrows with animation
            java.util.List<java.util.List<PipelineSimulator.Hazard>> hazards = result.cycleHazards;
            if (hazards != null && cycleIndex < hazards.size()) {
                int idx = 0;
                for (PipelineSimulator.Hazard haz : hazards.get(cycleIndex)) {
                    int from = haz.fromStage;
                    int to = haz.toStage;
                    int x1 = centersX[from];
                    int x2 = centersX[to];
                    int yTop = y - 6;
                    int yBottom = y + boxH + 6;
                    // forwarded: smooth curved arrow with moving dot
                    if (haz.forwarded) {
                        g2.setColor(new Color(34,139,230));
                        g2.setStroke(new BasicStroke(2f));
                        // control point for curve
                        int cx = (x1 + x2) / 2;
                        int cy = y - 36; // arc above boxes
                        // draw quadratic curve
                        java.awt.geom.QuadCurve2D qc = new java.awt.geom.QuadCurve2D.Float();
                        qc.setCurve(x1, yBottom, cx, cy, x2, yTop);
                        g2.draw(qc);
                        // moving dot along curve (or static for reduced motion)
                        if (animateForwarding && !reducedMotion) {
                            double tbase = ((animTick * 6) + idx * 18) % 100 / 100.0;
                            // draw a short trail of faded dots behind the main dot
                            for (int s=4;s>=0;s--) {
                                double t = tbase - s*0.03;
                                if (t < 0) t += 1.0;
                                double one = 1 - t;
                                double px = one*one*x1 + 2*one*t*cx + t*t*x2;
                                double py = one*one*yBottom + 2*one*t*cy + t*t*yTop;
                                int size = 14 - s*2;
                                int alpha = 220 - s*40;
                                g2.setColor(new Color(255,220,100, Math.max(40, alpha)));
                                g2.fillOval((int)px-size/2, (int)py-size/2, size, size);
                            }
                        } else {
                            // static marker at midpoint
                            double t = 0.5;
                            double one = 1 - t;
                            double px = one*one*x1 + 2*one*t*cx + t*t*x2;
                            double py = one*one*yBottom + 2*one*t*cy + t*t*yTop;
                            g2.setColor(new Color(200,200,200));
                            g2.fillOval((int)px-6, (int)py-6, 12,12);
                        }
                        // label reg near mid
                            g2.setFont(g2.getFont().deriveFont(Font.PLAIN,11f));
                        String lbl = "R" + haz.register + " (F)";
                        g2.setColor(Color.DARK_GRAY);
                        g2.drawString(lbl, cx - 18, cy - 6 - idx*6);
                    } else {
                        // stall: arrow coming from above, pointing down into destination stage
                        g2.setColor(new Color(200,50,60));
                        g2.setStroke(new BasicStroke(2f));
                        int sx = x2;
                        int sy = y - boxH - 20; // start above
                        int ex = x2;
                        int ey = yTop + 4;
                        // dash/pulse line
                        float[] dash = {6f,6f};
                        g2.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 1f, dash, 0f));
                        g2.drawLine(sx, sy, ex, ey);
                        // arrowhead pointing down
                        Polygon arrow = new Polygon();
                        arrow.addPoint(ex, ey+6);
                        arrow.addPoint(ex-6, ey-2);
                        arrow.addPoint(ex+6, ey-2);
                        g2.fill(arrow);
                        // pulsing circle near arrowhead (or static marker if disabled/reduced motion)
                        if (animateStalls && !reducedMotion) {
                            double t = (Math.sin((animTick*0.12)+idx) + 1)/2.0;
                            int r = 6 + (int)(4*t);
                            g2.setColor(new Color(255,120,120,180));
                            g2.fillOval(ex - r, ey - r, r*2, r*2);
                        } else {
                            int r = 6;
                            g2.setColor(new Color(220,100,100,200));
                            g2.fillOval(ex - r, ey - r, r*2, r*2);
                        }
                        // label reg
                        g2.setFont(g2.getFont().deriveFont(Font.PLAIN,11f));
                        String lbl = "R" + haz.register + " (S)";
                        g2.setColor(Color.DARK_GRAY);
                        g2.drawString(lbl, ex - 18, sy - 6);
                    }
                    idx++;
                }
            }
        }

        // legend (icons matching visuals)
        g2.setColor(Color.DARK_GRAY);
        g2.setFont(g2.getFont().deriveFont(Font.BOLD,12f));
        g2.drawString("Legend:", 8, 16);
        // stall icon (vertical arrow + circle)
        int lx = 72; int ly = 6;
        g2.setColor(new Color(200,50,60));
        g2.setStroke(new BasicStroke(2f));
        g2.drawLine(lx+6, ly+2, lx+6, ly+16);
        Polygon lar = new Polygon(); lar.addPoint(lx+6, ly+18); lar.addPoint(lx, ly+12); lar.addPoint(lx+12, ly+12); g2.fill(lar);
        g2.setColor(new Color(220,100,100,200)); g2.fillOval(lx+2, ly+6, 8,8);
        g2.setColor(Color.BLACK); g2.drawString("stall", lx+28, ly+12);
        // forwarded icon (curve + dot)
        int fx = 152; int fy = 6;
        g2.setColor(new Color(34,139,230));
        java.awt.geom.QuadCurve2D q = new java.awt.geom.QuadCurve2D.Float();
        q.setCurve(fx, fy+18, fx+12, fy, fx+24, fy+12);
        g2.draw(q);
        g2.setColor(new Color(255,200,80)); g2.fillOval(fx+10, fy+6, 8,8);
        g2.setColor(Color.BLACK); g2.drawString("forwarded", fx+36, fy+12);
    }
}
