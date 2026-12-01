package test.pipeline;

import java.io.File;
import java.util.ArrayList;

import mars.Globals;
import mars.MIPSprogram;
import mars.mips.hardware.Memory;
import mars.simulator.pipeline.DynamicTraceRecorder;
import mars.simulator.pipeline.model.PipelineConfig;
import mars.simulator.pipeline.model.PipelineSchedule;
import mars.simulator.pipeline.model.StallCause;

/** Headless Phase 4 timing and accounting checks. */
public class PipelineScheduleTest {
    public static void main(String[] args) throws Exception {
        Globals.initialize(false);
        DynamicTraceRecorder.TraceResult straight = record("straight_line.asm", false);
        PipelineConfig clean = new PipelineConfig(PipelineConfig.ForwardingMode.FULL, true,
                PipelineConfig.BranchResolutionStage.EX, PipelineConfig.BranchPolicy.STALL, false, 8);
        PipelineSchedule cleanSchedule = PipelineSchedule.build(straight, clean);
        check(cleanSchedule.totalCycles() == straight.entries.size() + 4, "clean N+4 timing");
        check(lost(cleanSchedule) == cleanSchedule.totalCycles() - (straight.entries.size() + 4),
                "clean accounting");

        DynamicTraceRecorder.TraceResult loop = record("loop_5.asm", false);
        PipelineConfig noForward = new PipelineConfig(PipelineConfig.ForwardingMode.NONE, true,
                PipelineConfig.BranchResolutionStage.EX, PipelineConfig.BranchPolicy.STALL, false, 8);
        PipelineSchedule loopSchedule = PipelineSchedule.build(loop, noForward);
        check(lost(loopSchedule) == loopSchedule.totalCycles() - (loop.entries.size() + 4),
                "hazard accounting");
        check(loopSchedule.statistics().cyclesLostByCause.get(StallCause.RAW_NO_FORWARD) > 0,
                "loop should expose RAW stalls");
        System.out.println("PipelineScheduleTest: PASS");
    }

    private static DynamicTraceRecorder.TraceResult record(String name, boolean delayed) throws Exception {
        Globals.getSettings().setDelayedBranchingEnabledNonPersistent(delayed);
        MIPSprogram program = new MIPSprogram();
        program.readSource(new File("MARS-MIPS/test/fixtures/" + name).getPath());
        program.tokenize();
        ArrayList programs = new ArrayList(); programs.add(program);
        program.assemble(programs, true);
        return new DynamicTraceRecorder(1000).record(program);
    }

    private static int lost(PipelineSchedule schedule) {
        int total = 0;
        for (Integer value : schedule.statistics().cyclesLostByCause.values()) total += value;
        return total;
    }
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
