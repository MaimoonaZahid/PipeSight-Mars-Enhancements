package mars.simulator.pipeline;

import java.util.List;

import mars.simulator.pipeline.model.HazardExplanation;
import mars.simulator.pipeline.model.PipelineConfig;
import mars.simulator.pipeline.model.PipelineSchedule;

/**
 * Convenience forwarder to {@link mars.simulator.pipeline.model.HazardExplainer}.
 */
public final class HazardExplainer {
    private HazardExplainer() { }

    public static List<HazardExplanation> explain(DynamicTraceRecorder.TraceResult trace,
                                                  PipelineSchedule schedule,
                                                  PipelineConfig config) {
        return mars.simulator.pipeline.model.HazardExplainer.explain(trace, schedule, config);
    }

    public static List<HazardExplanation> explain(DynamicTraceRecorder.TraceResult trace,
                                                  PipelineSchedule schedule) {
        return mars.simulator.pipeline.model.HazardExplainer.explain(trace, schedule);
    }
}

