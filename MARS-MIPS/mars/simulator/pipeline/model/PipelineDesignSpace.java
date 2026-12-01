package mars.simulator.pipeline.model;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import mars.simulator.pipeline.DynamicTraceRecorder;

/** Exhaustive forwarding/stage/predictor/delay-slot comparison for one trace. */
public final class PipelineDesignSpace {
    public static final class Entry {
        public final PipelineConfig config;
        public final PipelineSchedule schedule;
        public final boolean best;
        Entry(PipelineConfig config, PipelineSchedule schedule, boolean best) {
            this.config = config; this.schedule = schedule; this.best = best;
        }
        public String label() {
            return config.forwardingMode + "/" + config.branchResolutionStage + "/"
                    + config.branchPolicy + "/delay=" + config.delaySlotEnabled;
        }
    }

    public final List<Entry> entries;
    private PipelineDesignSpace(List<Entry> entries) { this.entries = Collections.unmodifiableList(entries); }

    public static PipelineDesignSpace compare(DynamicTraceRecorder.TraceResult trace, PipelineConfig base) {
        List<PipelineConfig> configs = new ArrayList<PipelineConfig>();
        for (PipelineConfig.ForwardingMode forwarding : PipelineConfig.ForwardingMode.values())
            for (PipelineConfig.BranchResolutionStage stage : PipelineConfig.BranchResolutionStage.values())
                for (PipelineConfig.BranchPolicy policy : PipelineConfig.BranchPolicy.values())
                    for (boolean delay : delayOptions(trace))
                        configs.add(new PipelineConfig(forwarding, base.regFileWritesFirstHalf, stage, policy,
                                delay, base.predictorTableSize));
        List<PipelineSchedule> schedules = new ArrayList<PipelineSchedule>();
        int bestCycles = Integer.MAX_VALUE;
        for (PipelineConfig config : configs) {
            PipelineSchedule schedule;
            try { schedule = PipelineSchedule.build(trace, config); }
            catch (AssertionError error) { throw new AssertionError("design config " + config.forwardingMode + "/"
                    + config.branchResolutionStage + "/" + config.branchPolicy + "/delay=" + config.delaySlotEnabled
                    + ": " + error.getMessage(), error); }
            schedules.add(schedule);
            bestCycles = Math.min(bestCycles, schedule.totalCycles());
        }
        List<Entry> result = new ArrayList<Entry>();
        for (int i = 0; i < configs.size(); i++) result.add(new Entry(configs.get(i), schedules.get(i), schedules.get(i).totalCycles() == bestCycles));
        return new PipelineDesignSpace(result);
    }

    /** A trace recorded with delayed branching only makes sense on delay-slot hardware, and vice versa. */
    private static boolean[] delayOptions(DynamicTraceRecorder.TraceResult trace) {
        return new boolean[] { trace.delayedBranching };
    }

    static List<PipelineConfig> hardwareAlternatives(DynamicTraceRecorder.TraceResult trace, PipelineConfig base) {
        List<PipelineConfig> result = new ArrayList<PipelineConfig>();
        for (PipelineConfig.ForwardingMode forwarding : PipelineConfig.ForwardingMode.values())
            for (PipelineConfig.BranchResolutionStage stage : PipelineConfig.BranchResolutionStage.values())
                for (PipelineConfig.BranchPolicy policy : PipelineConfig.BranchPolicy.values())
                    for (boolean delay : delayOptions(trace))
                        result.add(new PipelineConfig(forwarding, base.regFileWritesFirstHalf, stage, policy,
                                delay, base.predictorTableSize));
        return result;
    }

    public void writeCsv(File file) throws IOException {
        FileWriter writer = new FileWriter(file);
        try {
            writer.write("forwarding,branchStage,predictor,delaySlot,cycles,cpi,best\n");
            for (Entry entry : entries) {
                writer.write(entry.config.forwardingMode + "," + entry.config.branchResolutionStage + ","
                        + entry.config.branchPolicy + "," + entry.config.delaySlotEnabled + ","
                        + entry.schedule.totalCycles() + "," + entry.schedule.statistics().cpi + ","
                        + entry.best + "\n");
            }
        } finally { writer.close(); }
    }
}
