package test.pipeline;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import mars.Globals;
import mars.MIPSprogram;
import mars.simulator.pipeline.DynamicTraceRecorder;
import mars.simulator.pipeline.PipelineSamples;
import mars.simulator.pipeline.model.PipelineConfig;
import mars.simulator.pipeline.model.PipelineConfig.BranchPolicy;
import mars.simulator.pipeline.model.PipelineConfig.BranchResolutionStage;
import mars.simulator.pipeline.model.PipelineConfig.ForwardingMode;
import mars.simulator.pipeline.model.PipelineDesignSpace;
import mars.simulator.pipeline.model.PipelineSchedule;
import mars.simulator.pipeline.model.StallCause;

/**
 * Regenerates the evaluation tables in EVALUATION.md from the bundled samples. Not a test:
 * run with  java -cp ... test.pipeline.EvaluationReport  (see EVALUATION.md). Output is
 * deterministic, so the committed tables can be checked by re-running this class.
 */
public class EvaluationReport {
    public static void main(String[] args) throws Exception {
        Globals.initialize(false);
        List<String> names = new ArrayList<String>();
        List<DynamicTraceRecorder.TraceResult> traces = new ArrayList<DynamicTraceRecorder.TraceResult>();
        for (PipelineSamples.Sample s : PipelineSamples.all()) {
            MIPSprogram p = PipelineSamples.assemble(s);
            names.add(s.name);
            traces.add(new DynamicTraceRecorder(100000).record(p));
        }
        System.out.println("### Table 1. Cycles and CPI per bundled sample (resolve in EX, predict-not-taken, RF writes first half)\n");
        System.out.println("| Sample | Instr. | Full fwd (cycles / CPI) | EX/MEM-only | No fwd | Load-use | Control | Other RAW |");
        System.out.println("|---|---:|---:|---:|---:|---:|---:|---:|");
        for (int i = 0; i < names.size(); i++) {
            DynamicTraceRecorder.TraceResult t = traces.get(i);
            StringBuilder row = new StringBuilder("| " + names.get(i) + " | " + t.entries.size());
            PipelineSchedule full = null;
            for (ForwardingMode f : new ForwardingMode[] {ForwardingMode.FULL, ForwardingMode.EX_MEM_ONLY, ForwardingMode.NONE}) {
                PipelineSchedule s = PipelineSchedule.build(t, new PipelineConfig(f, true, BranchResolutionStage.EX,
                        BranchPolicy.PREDICT_NOT_TAKEN, false, 64));
                if (f == ForwardingMode.FULL) full = s;
                row.append(String.format(" | %d / %.3f", s.totalCycles(), s.statistics().cpi));
            }
            java.util.Map<StallCause, Integer> m = full.statistics().cyclesLostByCause;
            int raw = m.get(StallCause.RAW_NO_FORWARD) + m.get(StallCause.BRANCH_OPERAND);
            row.append(" | ").append(m.get(StallCause.LOAD_USE)).append(" | ").append(m.get(StallCause.CONTROL_FLUSH))
               .append(" | ").append(raw).append(" |");
            System.out.println(row);
        }
        System.out.println("\n(The three right-hand columns break down lost cycles under full forwarding.)\n");

        System.out.println("### Table 2. Design-space sweep (every forwarding x resolve-stage x branch-policy combination)\n");
        System.out.println("| Sample | Configs | Best CPI (config) | Worst CPI (config) | Worst / best |");
        System.out.println("|---|---:|---|---|---:|");
        for (int i = 0; i < names.size(); i++) {
            PipelineDesignSpace space = PipelineDesignSpace.compare(traces.get(i), new PipelineConfig());
            PipelineDesignSpace.Entry best = null, worst = null;
            for (PipelineDesignSpace.Entry e : space.entries) {
                if (best == null || e.schedule.statistics().cpi < best.schedule.statistics().cpi) best = e;
                if (worst == null || e.schedule.statistics().cpi > worst.schedule.statistics().cpi) worst = e;
            }
            System.out.println(String.format("| %s | %d | %.3f (%s) | %.3f (%s) | %.2fx |", names.get(i), space.entries.size(),
                    best.schedule.statistics().cpi, best.label(), worst.schedule.statistics().cpi, worst.label(),
                    worst.schedule.statistics().cpi / best.schedule.statistics().cpi));
        }
    }
}
