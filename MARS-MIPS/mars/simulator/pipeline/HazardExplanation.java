package mars.simulator.pipeline;

import mars.simulator.pipeline.model.PipelineConfig;
import mars.simulator.pipeline.model.StallCause;

/**
 * Convenience alias for {@link mars.simulator.pipeline.model.HazardExplanation}.
 */
public class HazardExplanation extends mars.simulator.pipeline.model.HazardExplanation {
    public HazardExplanation(StallCause hazardType,
                             String producerInstruction, int producerLine, int producerIndex,
                             String consumerInstruction, int consumerLine, int consumerIndex,
                             String register, int registerNumber,
                             String producerReadyStage, String consumerNeedStage,
                             int stallCycles, int flushedCycles, int cycle,
                             PipelineConfig.ForwardingMode forwardingMode,
                             String summary, String detail, String fixHint) {
        super(hazardType, producerInstruction, producerLine, producerIndex,
                consumerInstruction, consumerLine, consumerIndex,
                register, registerNumber, producerReadyStage, consumerNeedStage,
                stallCycles, flushedCycles, cycle, forwardingMode,
                summary, detail, fixHint);
    }
}

