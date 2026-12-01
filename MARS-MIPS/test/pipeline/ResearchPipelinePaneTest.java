package test.pipeline;

import java.util.Collections;

import mars.Globals;
import mars.simulator.pipeline.DynamicTraceRecorder;
import mars.simulator.pipeline.ResearchPipelinePane;
import javax.swing.JCheckBox;
import java.awt.Component;
import java.awt.Container;
import mars.simulator.pipeline.model.PipelineConfig;
import mars.simulator.pipeline.model.PipelineSchedule;

/** Headless smoke test for the new Swing composition and config binding. */
public final class ResearchPipelinePaneTest {
    public static void main(String[] args) {
        System.setProperty("java.awt.headless", "true");
        Globals.initialize(false);
        ResearchPipelinePane pane = new ResearchPipelinePane();
        final int[] changes = {0};
        pane.setConfigListener(config -> changes[0]++);
        PipelineConfig config = pane.getConfig();
        check(config.forwardingMode == PipelineConfig.ForwardingMode.FULL, "default forwarding");
        check(config.regFileWritesFirstHalf, "default register-file timing");
        PipelineSchedule schedule = PipelineSchedule.build(
                DynamicTraceRecorder.TraceResult.synthetic(Collections.<DynamicTraceRecorder.TraceEntry>emptyList()), config);
        pane.load(DynamicTraceRecorder.TraceResult.synthetic(Collections.<DynamicTraceRecorder.TraceEntry>emptyList()), schedule);
        check(changes[0] == 0, "loading a trace does not spuriously change configuration");
        java.awt.Color lightBackground = pane.getBackground();
        JCheckBox darkToggle = findDarkToggle(pane);
        check(darkToggle != null, "dark theme control exists");
        darkToggle.doClick();
        check(!pane.getBackground().equals(lightBackground), "dark theme updates the complete analyzer root");
        darkToggle.doClick();
        check(pane.getBackground().equals(lightBackground), "light theme restores the analyzer palette");
        System.out.println("ResearchPipelinePaneTest: PASS");
    }

    private static JCheckBox findDarkToggle(Container root) {
        for (Component component : root.getComponents()) {
            if (component instanceof JCheckBox && "Dark theme".equals(((JCheckBox) component).getText()))
                return (JCheckBox) component;
            if (component instanceof Container) {
                JCheckBox found = findDarkToggle((Container) component);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
