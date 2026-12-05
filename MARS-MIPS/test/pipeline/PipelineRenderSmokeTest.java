package test.pipeline;

import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

import javax.swing.JCheckBox;
import javax.swing.JTabbedPane;

import mars.Globals;
import mars.simulator.pipeline.DynamicTraceRecorder;
import mars.simulator.pipeline.PipelineSamples;
import mars.simulator.pipeline.ResearchPipelinePane;
import mars.simulator.pipeline.model.PipelineConfig;
import mars.simulator.pipeline.model.PipelineSchedule;

/**
 * Paints the complete analyzer offscreen for every bundled sample, in light and dark themes, under
 * every branch policy and every tab. Catches exceptions in drawing/table code that model tests
 * never reach, and checks each rendering is not blank.
 */
public class PipelineRenderSmokeTest {
    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        Globals.initialize(false);
        int renders = 0;
        for (PipelineSamples.Sample sample : PipelineSamples.all()) {
            DynamicTraceRecorder.TraceResult trace = new DynamicTraceRecorder(100000).record(PipelineSamples.assemble(sample));
            for (boolean dark : new boolean[] {false, true}) {
                for (PipelineConfig.BranchPolicy policy : PipelineConfig.BranchPolicy.values()) {
                    ResearchPipelinePane pane = new ResearchPipelinePane();
                    if (dark) toggle(pane, "Dark theme");
                    pane.setSize(1300, 850);
                    PipelineConfig cfg = new PipelineConfig(PipelineConfig.ForwardingMode.EX_MEM_ONLY, true,
                            PipelineConfig.BranchResolutionStage.EX, policy, false, 16);
                    pane.load(trace, PipelineSchedule.build(trace, cfg));
                    for (JTabbedPane tabs : tabbedPanes(pane)) {
                        for (int i = 0; i < tabs.getTabCount(); i++) {
                            tabs.setSelectedIndex(i);
                            render(pane, sample.name + " dark=" + dark + " " + policy + " tab=" + i);
                            renders++;
                        }
                    }
                }
            }
        }
        System.out.println("PipelineRenderSmokeTest: PASS (" + renders + " renderings, none blank, no exceptions)");
    }

    static void render(ResearchPipelinePane pane, String where) {
        layout(pane);
        BufferedImage img = new BufferedImage(1300, 850, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        try {
            g.setColor(Color.MAGENTA); g.fillRect(0, 0, 1300, 850);
            pane.paint(g);
        } catch (RuntimeException e) {
            throw new AssertionError(where + ": paint threw " + e, e);
        } finally { g.dispose(); }
        int magenta = Color.MAGENTA.getRGB() & 0xffffff, painted = 0;
        for (int y = 0; y < 850; y += 9) for (int x = 0; x < 1300; x += 9) if ((img.getRGB(x, y) & 0xffffff) != magenta) painted++;
        if (painted < 2000) throw new AssertionError(where + ": rendering is mostly blank (" + painted + " painted samples)");
    }

    static void layout(Container c) { c.doLayout(); for (Component k : c.getComponents()) if (k instanceof Container) layout((Container) k); }

    static java.util.List<JTabbedPane> tabbedPanes(Container root) {
        java.util.List<JTabbedPane> found = new java.util.ArrayList<JTabbedPane>();
        for (Component c : root.getComponents()) {
            if (c instanceof JTabbedPane) found.add((JTabbedPane) c);
            if (c instanceof Container) found.addAll(tabbedPanes((Container) c));
        }
        return found;
    }

    static void toggle(Container root, String text) {
        for (Component c : root.getComponents()) {
            if (c instanceof JCheckBox && text.equals(((JCheckBox) c).getText())) { ((JCheckBox) c).doClick(); return; }
            if (c instanceof Container) toggle((Container) c, text);
        }
    }
}
