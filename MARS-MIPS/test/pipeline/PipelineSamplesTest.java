package test.pipeline;

import mars.Globals;
import mars.MIPSprogram;
import mars.simulator.pipeline.DynamicTraceRecorder;
import mars.simulator.pipeline.PipelineSamples;
import mars.simulator.pipeline.PipelineDiagramPanel;
import mars.simulator.pipeline.PipelineStory;
import mars.simulator.pipeline.model.PipelineConfig;
import mars.simulator.pipeline.model.PipelineSchedule;
import mars.simulator.pipeline.model.PipelineStage;
import mars.simulator.pipeline.model.StallCause;

/** Headless checks that bundled teaching samples exercise their intended hazards. */
public final class PipelineSamplesTest {
    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        Globals.initialize(false);
        PipelineConfig config = PipelineConfig.defaults();
        check(PipelineSamples.all().size() == 5, "five bundled samples");
        for (PipelineSamples.Sample sample : PipelineSamples.all()) {
            MIPSprogram program = PipelineSamples.assemble(sample);
            DynamicTraceRecorder.TraceResult trace = new DynamicTraceRecorder(10000).record(program);
            check(trace.exception == null && trace.completed, sample.name + " should execute");
            PipelineSchedule schedule = PipelineSchedule.build(trace, config);
            check(PipelineStory.summary(trace, schedule).contains("instructions"), sample.name + " summary");
            PipelineDiagramPanel diagram = new PipelineDiagramPanel();
            diagram.setData(trace, schedule);
            check(diagram.getCycleMinimum() == 0 && diagram.getCycleMaximum() == schedule.totalCycles() - 1,
                    sample.name + " scrubber bounds");
            double card = PipelineStory.cardPosition(0, PipelineStage.IF, 0, 0.5, schedule);
            check(card >= 0.0 && card <= 4.0, sample.name + " card position");
            if (sample.name.startsWith("Array sum: load-use")) {
                check(count(schedule, StallCause.LOAD_USE) > 0, sample.name + " load-use");
                check(count(schedule, StallCause.CONTROL_FLUSH) > 0, sample.name + " branch flush");
            } else if (sample.name.equals("Array sum: manually reordered")) {
                check(count(schedule, StallCause.CONTROL_FLUSH) > 0, sample.name + " branch flush");
            } else if (sample.name.equals("Hazard-free baseline")) {
                for (StallCause cause : StallCause.values()) check(count(schedule, cause) == 0,
                        sample.name + " should be hazard free");
            } else {
                check(count(schedule, StallCause.CONTROL_FLUSH) > 0, sample.name + " branch flush");
            }
            if (sample.name.startsWith("Array sum: load-use")) {
                boolean foundCallout = false;
                for (int cycle = 0; cycle < schedule.totalCycles(); cycle++)
                    if (!PipelineStory.callout(trace, schedule, cycle).isEmpty()) foundCallout = true;
                check(foundCallout, sample.name + " hazard callout");
            }
        }
        System.out.println("PipelineSamplesTest: PASS");
    }

    private static int count(PipelineSchedule schedule, StallCause cause) {
        return schedule.statistics().cyclesLostByCause.get(cause).intValue();
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
