package mars.simulator.pipeline.model;

/** Immutable configuration for the classic five-stage pipeline model. */
public final class PipelineConfig {
    public enum ForwardingMode { NONE, FULL, EX_MEM_ONLY }
    public enum BranchResolutionStage { ID, EX, MEM }
    public enum BranchPolicy { STALL, PREDICT_NOT_TAKEN, ONE_BIT, TWO_BIT }

    public final ForwardingMode forwardingMode;
    public final boolean regFileWritesFirstHalf;
    public final BranchResolutionStage branchResolutionStage;
    public final BranchPolicy branchPolicy;
    public final boolean delaySlotEnabled;
    public final int predictorTableSize;

    public PipelineConfig() {
        this(ForwardingMode.FULL, true, BranchResolutionStage.EX,
                BranchPolicy.STALL, false, 64);
    }

    public PipelineConfig(ForwardingMode forwardingMode, boolean regFileWritesFirstHalf,
                          BranchResolutionStage branchResolutionStage,
                          BranchPolicy branchPolicy, boolean delaySlotEnabled,
                          int predictorTableSize) {
        if (forwardingMode == null || branchResolutionStage == null || branchPolicy == null)
            throw new IllegalArgumentException("pipeline enum options must not be null");
        if (predictorTableSize <= 0) throw new IllegalArgumentException("predictor table size must be positive");
        this.forwardingMode = forwardingMode;
        this.regFileWritesFirstHalf = regFileWritesFirstHalf;
        this.branchResolutionStage = branchResolutionStage;
        this.branchPolicy = branchPolicy;
        this.delaySlotEnabled = delaySlotEnabled;
        this.predictorTableSize = predictorTableSize;
    }

    public static PipelineConfig defaults() { return new PipelineConfig(); }
}
