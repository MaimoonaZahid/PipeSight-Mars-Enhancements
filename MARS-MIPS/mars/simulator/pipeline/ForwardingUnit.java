package mars.simulator.pipeline;

import mars.ProgramStatement;

/**
 * Simple forwarding unit heuristics: determines whether a RAW hazard between
 * producer (in EX/MEM) and consumer (in EX) can be resolved via forwarding
 * from EX stage or MEM stage.
 */
/** @deprecated Use {@code mars.simulator.pipeline.model.PipelineSchedule}; this legacy heuristic is retained only for compatibility. */
@Deprecated
public class ForwardingUnit {

    /**
     * Returns true if EX->EX forwarding can resolve hazard between producer in EX and consumer in EX.
     */
    public static boolean canForwardFromEx(ProgramStatement producer, ProgramStatement consumer) {
        // For our conservative analyzer, assume ALU results available in EX for forwarding
        if (producer == null || consumer == null) return false;
        int pd = HazardDetector.getDestinationRegister(producer);
        if (pd < 0) return false;
        int[] cop = consumer.getOperands();
        if (cop == null) return false;
        for (int r : cop) if (r == pd) return true;
        return false;
    }

    /**
     * Returns true if MEM->EX forwarding can resolve hazard between producer in MEM and consumer in EX.
     */
    public static boolean canForwardFromMem(ProgramStatement producer, ProgramStatement consumer) {
        // In many pipelines load produces data in MEM stage, so allow MEM forwarding
        return canForwardFromEx(producer, consumer);
    }
}
