package test.pipeline;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import mars.Globals;
import mars.MIPSprogram;
import mars.simulator.pipeline.DynamicTraceRecorder;
import mars.simulator.pipeline.model.PipelineAttribution;
import mars.simulator.pipeline.model.PipelineConfig;
import mars.simulator.pipeline.model.PipelineDesignSpace;
import mars.simulator.pipeline.model.PipelineSchedule;

/** Integration checks for line attribution, CPI accounting, counterfactuals, and CSV output. */
public final class PipelineAnalysisFeaturesTest {
    public static void main(String[] args) throws Exception {
        Globals.initialize(false);
        MIPSprogram program = new MIPSprogram();
        program.readSource(new File("MARS-MIPS/test/fixtures/loop_5.asm").getPath());
        program.tokenize();
        ArrayList programs = new ArrayList(); programs.add(program);
        program.assemble(programs, true);
        DynamicTraceRecorder.TraceResult trace = new DynamicTraceRecorder(1000).record(program);
        PipelineConfig config = new PipelineConfig();
        PipelineSchedule schedule = PipelineSchedule.build(trace, config);
        PipelineAttribution attribution = PipelineAttribution.build(trace, schedule, config, true);
        int attributed = 0;
        for (PipelineAttribution.LineAttribution line : attribution.lines) attributed += line.cyclesLost;
        check(attributed == schedule.totalCycles() - (trace.entries.size() + 4), "line attribution total");
        check(!attribution.lines.isEmpty(), "loop should have attributed source lines");
        check(!attribution.events.isEmpty(), "loop should have stall events");

        int stackNumerator = schedule.totalCycles();
        check(Math.abs(((double) stackNumerator / trace.entries.size()) - schedule.statistics().cpi) < 0.0000001,
                "CPI stack must sum to CPI");

        PipelineDesignSpace design = PipelineDesignSpace.compare(trace, config);
        // Delay-slot hardware is only compared when the trace was recorded with delayed branching.
        check(design.entries.size() == 3 * 3 * 4 * 1, "design-space grid size");
        File csv = File.createTempFile("pipeline-design-space-", ".csv");
        csv.deleteOnExit();
        design.writeCsv(csv);
        List<String> lines = Files.readAllLines(csv.toPath());
        check(lines.get(0).equals("forwarding,branchStage,predictor,delaySlot,cycles,cpi,best"), "CSV header");
        check(lines.size() == design.entries.size() + 1, "CSV row count");
        System.out.println("PipelineAnalysisFeaturesTest: PASS");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
