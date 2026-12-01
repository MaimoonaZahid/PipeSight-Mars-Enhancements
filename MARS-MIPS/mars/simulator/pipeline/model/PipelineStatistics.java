package mars.simulator.pipeline.model;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/** Summary statistics for a generated schedule. */
public final class PipelineStatistics {
    public final int instructionCount;
    public final int totalCycles;
    public final double cpi;
    public final Map<StallCause, Integer> cyclesLostByCause;

    PipelineStatistics(int instructionCount, int totalCycles, EnumMap<StallCause, Integer> causes) {
        this.instructionCount = instructionCount;
        this.totalCycles = totalCycles;
        this.cpi = instructionCount == 0 ? 0.0 : ((double) totalCycles) / instructionCount;
        this.cyclesLostByCause = Collections.unmodifiableMap(new EnumMap<StallCause, Integer>(causes));
    }
}
