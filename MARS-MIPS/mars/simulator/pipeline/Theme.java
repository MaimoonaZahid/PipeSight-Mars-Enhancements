package mars.simulator.pipeline;

import java.awt.Color;
import java.awt.Font;

import mars.simulator.pipeline.model.StallCause;

/** Small shared visual system for the teaching-oriented pipeline views. */
public final class Theme {
    public final boolean dark;
    public final Color background;
    public final Color surface;
    public final Color text;
    public final Color mutedText;
    public final Color grid;
    public final Color[] stages;

    private Theme(boolean dark) {
        this.dark = dark;
        background = dark ? new Color(28, 32, 40) : new Color(247, 249, 252);
        surface = dark ? new Color(42, 48, 59) : Color.WHITE;
        text = dark ? new Color(240, 243, 248) : new Color(35, 40, 48);
        mutedText = dark ? new Color(180, 190, 205) : new Color(90, 98, 110);
        grid = dark ? new Color(75, 84, 100) : new Color(218, 224, 232);
        stages = dark ? new Color[] {
                new Color(47, 119, 181), new Color(42, 151, 130), new Color(139, 103, 190),
                new Color(207, 126, 50), new Color(174, 82, 120)
        } : new Color[] {
                new Color(76, 143, 204), new Color(62, 171, 145), new Color(145, 116, 205),
                new Color(224, 146, 71), new Color(196, 100, 142)
        };
    }

    public static Theme light() { return new Theme(false); }
    public static Theme dark() { return new Theme(true); }

    public Color cause(StallCause cause) {
        if (cause == null) return new Color(150, 160, 175);
        switch (cause) {
            case LOAD_USE: return new Color(235, 158, 50);
            case RAW_NO_FORWARD: return new Color(218, 83, 91);
            case BRANCH_OPERAND: return new Color(151, 103, 213);
            case CONTROL_FLUSH: return new Color(54, 143, 205);
            default: return new Color(125, 135, 148);
        }
    }

    public Font heading(Font base) { return base.deriveFont(Font.BOLD, 14f); }
    public Font body(Font base) { return base.deriveFont(Font.PLAIN, 12f); }
}
