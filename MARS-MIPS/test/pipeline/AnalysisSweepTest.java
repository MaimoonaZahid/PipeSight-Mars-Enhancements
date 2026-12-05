package test.pipeline;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import mars.Globals;
import mars.MIPSprogram;
import mars.simulator.pipeline.DynamicTraceRecorder;
import mars.simulator.pipeline.PipelineSamples;
import mars.simulator.pipeline.PipelineStory;
import mars.simulator.pipeline.model.HazardExplainer;
import mars.simulator.pipeline.model.HazardExplanation;
import mars.simulator.pipeline.model.PipelineAttribution;
import mars.simulator.pipeline.model.PipelineConfig;
import mars.simulator.pipeline.model.PipelineSchedule;
import mars.simulator.pipeline.model.StallCause;

/**
 * Cross-layer invariants over every bundled sample and fixture under every configuration:
 * the explanations, the source attribution and the statistics must all account for exactly the
 * same lost cycles, and no user-visible text may be blank or contain "null".
 */
public class AnalysisSweepTest {
    public static void main(String[] args) throws Exception {
        Globals.initialize(false);
        int checked = 0;
        List<String> names = new ArrayList<String>();
        List<File> files = new ArrayList<File>();
        File dir = new File("MARS-MIPS/test/fixtures");
        for (File f : dir.listFiles()) if (f.getName().endsWith(".asm")) { names.add(f.getName()); files.add(f); }
        for (boolean delayed : new boolean[] {false, true}) {
            List<DynamicTraceRecorder.TraceResult> traces = new ArrayList<DynamicTraceRecorder.TraceResult>();
            List<String> labels = new ArrayList<String>();
            Globals.getSettings().setDelayedBranchingEnabledNonPersistent(delayed);
            for (PipelineSamples.Sample s : PipelineSamples.all()) {
                traces.add(new DynamicTraceRecorder(100000).record(PipelineSamples.assemble(s)));
                labels.add("sample:" + s.name + " delayed=" + delayed);
            }
            for (int i = 0; i < files.size(); i++) {
                MIPSprogram p = new MIPSprogram();
                p.readSource(files.get(i).getPath()); p.tokenize();
                ArrayList<MIPSprogram> l = new ArrayList<MIPSprogram>(); l.add(p); p.assemble(l, true);
                traces.add(new DynamicTraceRecorder(100000).record(p));
                labels.add("fixture:" + names.get(i) + " delayed=" + delayed);
            }
            for (int t = 0; t < traces.size(); t++) {
                DynamicTraceRecorder.TraceResult trace = traces.get(t);
                if (trace.exception != null || !trace.completed) continue;
                for (PipelineConfig.ForwardingMode f : PipelineConfig.ForwardingMode.values())
                    for (boolean fh : new boolean[] {true, false})
                        for (PipelineConfig.BranchResolutionStage st : PipelineConfig.BranchResolutionStage.values())
                            for (PipelineConfig.BranchPolicy bp : PipelineConfig.BranchPolicy.values()) {
                                PipelineConfig cfg = new PipelineConfig(f, fh, st, bp, delayed, 8);
                                String where = labels.get(t) + " " + f + " fh=" + fh + " " + st + " " + bp;
                                sweep(trace, cfg, where);
                                checked++;
                            }
            }
        }
        System.out.println("AnalysisSweepTest: PASS (" + checked + " trace x configuration combinations)");
    }

    static void sweep(DynamicTraceRecorder.TraceResult trace, PipelineConfig cfg, String where) {
        PipelineSchedule s = PipelineSchedule.build(trace, cfg);
        int lost = s.totalCycles() - (trace.entries.size() + 4);

        int explained = 0;
        for (HazardExplanation e : HazardExplainer.explain(trace, s, cfg)) {
            for (String text : new String[] {e.summary, e.detail, e.fixHint}) {
                check(text != null && !text.trim().isEmpty(), where + ": blank explanation text");
                check(!text.contains("null"), where + ": explanation contains 'null': " + text);
            }
            explained += e.stallCycles;   // flushedCycles repeats the same count for control flushes
        }
        check(explained == lost, where + ": explanations cover " + explained + " cycles but " + lost + " were lost");

        PipelineAttribution a = PipelineAttribution.build(trace, s, cfg, true);
        int attributed = 0;
        for (PipelineAttribution.LineAttribution l : a.lines) attributed += l.cyclesLost;
        check(attributed == lost, where + ": source attribution covers " + attributed + " cycles but " + lost + " were lost");

        int bySchedule = 0;
        for (StallCause c : StallCause.values()) bySchedule += s.statistics().cyclesLostByCause.get(c);
        check(bySchedule == lost, where + ": statistics cover " + bySchedule + " of " + lost);

        String summary = PipelineStory.summary(trace, s);
        check(summary != null && !summary.contains("null"), where + ": summary '" + summary + "'");
    }

    static void check(boolean c, String m) { if (!c) throw new AssertionError(m); }
}
