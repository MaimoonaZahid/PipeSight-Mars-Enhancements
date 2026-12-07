package mars.simulator.pipeline;

import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Insets;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.border.Border;

import mars.simulator.pipeline.model.StallCause;

/** Shared visual system for the pipeline analyzer views. */
public final class Theme {
    public final boolean dark;
    public final Color background;
    public final Color surface;
    public final Color surfaceAlt;
    public final Color text;
    public final Color mutedText;
    public final Color grid;
    public final Color border;
    public final Color accent;
    public final Color accentSurface;
    public final Color selection;
    public final Color[] stages;

    private Theme(boolean dark) {
        this.dark = dark;
        background = dark ? new Color(22, 26, 33) : new Color(243, 245, 249);
        surface = dark ? new Color(33, 38, 48) : Color.WHITE;
        surfaceAlt = dark ? new Color(41, 47, 59) : new Color(248, 250, 252);
        text = dark ? new Color(237, 241, 247) : new Color(30, 36, 46);
        mutedText = dark ? new Color(156, 168, 186) : new Color(100, 110, 126);
        grid = dark ? new Color(58, 66, 80) : new Color(224, 230, 238);
        border = dark ? new Color(56, 64, 78) : new Color(216, 222, 232);
        accent = dark ? new Color(77, 148, 255) : new Color(37, 99, 235);
        accentSurface = dark ? new Color(42, 62, 92) : new Color(235, 242, 255);
        selection = dark ? new Color(54, 82, 118) : new Color(219, 234, 254);
        stages = dark ? new Color[] {
                new Color(59, 130, 206), new Color(45, 168, 143), new Color(149, 111, 212),
                new Color(217, 136, 56), new Color(190, 90, 135)
        } : new Color[] {
                new Color(59, 130, 214), new Color(38, 166, 140), new Color(135, 102, 204),
                new Color(222, 136, 54), new Color(196, 92, 138)
        };
    }

    public static Theme light() { return new Theme(false); }
    public static Theme dark() { return new Theme(true); }

    public Color cause(StallCause cause) {
        if (cause == null) return new Color(150, 160, 175);
        switch (cause) {
            case LOAD_USE: return dark ? new Color(240, 168, 64) : new Color(217, 119, 6);
            case RAW_NO_FORWARD: return dark ? new Color(235, 96, 104) : new Color(220, 38, 38);
            case BRANCH_OPERAND: return dark ? new Color(167, 124, 232) : new Color(124, 58, 237);
            case CONTROL_FLUSH: return dark ? new Color(74, 163, 226) : new Color(2, 132, 199);
            case MULTI_CYCLE: return dark ? new Color(45, 212, 191) : new Color(13, 148, 136);
            case ICACHE_MISS: return dark ? new Color(244, 114, 182) : new Color(219, 39, 119);
            case DCACHE_MISS: return dark ? new Color(134, 214, 100) : new Color(77, 150, 30);
            case EXCEPTION: return dark ? new Color(250, 130, 90) : new Color(194, 65, 12);
            case STRUCTURAL: return dark ? new Color(190, 190, 90) : new Color(133, 120, 10);
            case TLB_MISS: return dark ? new Color(170, 150, 250) : new Color(109, 40, 217);
            default: return dark ? new Color(148, 158, 172) : new Color(100, 116, 139);
        }
    }

    public Color causeTint(StallCause cause) {
        return blend(surface, cause(cause), dark ? 0.24 : 0.16);
    }

    public Color stageTint(int stageIndex) {
        Color base = stages[Math.max(0, Math.min(stageIndex, stages.length - 1))];
        return blend(surface, base, dark ? 0.26 : 0.16);
    }

    public static String causeShortName(StallCause cause) {
        if (cause == null) return "Stall";
        switch (cause) {
            case LOAD_USE: return "Load-Use";
            case RAW_NO_FORWARD: return "RAW";
            case BRANCH_OPERAND: return "Branch Op";
            case CONTROL_FLUSH: return "Flush";
            case MULTI_CYCLE: return "Multi-cycle";
            case ICACHE_MISS: return "I-miss";
            case DCACHE_MISS: return "D-miss";
            case EXCEPTION: return "Exception";
            case STRUCTURAL: return "Structural";
            case TLB_MISS: return "TLB";
            default: return cause.name();
        }
    }

    public static Color blend(Color base, Color overlay, double ratio) {
        double r = Math.max(0.0, Math.min(1.0, ratio));
        int red = (int) Math.round(base.getRed() * (1.0 - r) + overlay.getRed() * r);
        int green = (int) Math.round(base.getGreen() * (1.0 - r) + overlay.getGreen() * r);
        int blue = (int) Math.round(base.getBlue() * (1.0 - r) + overlay.getBlue() * r);
        return new Color(red, green, blue);
    }

    public Border cardBorder() {
        return BorderFactory.createLineBorder(border, 1);
    }

    public Border cardBorder(int top, int left, int bottom, int right) {
        return BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(border, 1),
                BorderFactory.createEmptyBorder(top, left, bottom, right));
    }

    public void styleButton(JButton button, boolean primary) {
        button.setFocusPainted(false);
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        button.setOpaque(true);
        button.setFont(button.getFont().deriveFont(primary ? Font.BOLD : Font.PLAIN, 12f));
        if (primary) {
            button.setBackground(accent);
            button.setForeground(Color.WHITE);
            button.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(accent.darker(), 1),
                    BorderFactory.createEmptyBorder(5, 13, 5, 13)));
        } else {
            button.setBackground(surface);
            button.setForeground(text);
            button.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(border, 1),
                    BorderFactory.createEmptyBorder(5, 11, 5, 11)));
        }
        button.setMargin(new Insets(4, 10, 4, 10));
        Dimension pref = button.getPreferredSize();
        button.setPreferredSize(new Dimension(pref.width, 28));
    }

    public Font heading(Font base) { return base.deriveFont(Font.BOLD, 13f); }
    public Font body(Font base) { return base.deriveFont(Font.PLAIN, 12f); }
    public Font small(Font base) { return base.deriveFont(Font.PLAIN, 11f); }
    public Font mono(Font base, boolean bold, float size) {
        return new Font(Font.MONOSPACED, bold ? Font.BOLD : Font.PLAIN, Math.round(size));
    }
}
