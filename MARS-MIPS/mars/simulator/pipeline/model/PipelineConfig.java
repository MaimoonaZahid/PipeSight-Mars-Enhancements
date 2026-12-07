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
    /** Execute-stage latencies; never null. {@link ExecuteLatencies#unit()} means every op takes one cycle. */
    public final ExecuteLatencies latencies;
    /** Instruction cache, or null for a perfect (always-hit) instruction memory. */
    public final CacheConfig instructionCache;
    /** Data cache, or null for a perfect (always-hit) data memory. */
    public final CacheConfig dataCache;
    /**
     * Single shared memory port (a von Neumann style structural hazard): an instruction fetch loses the port
     * in any cycle a load/store is in MEM, so IF stalls. Only accesses that go to memory count: with an
     * instruction (data) cache, fetch (load/store) hits do not use the port, so the option only affects the
     * side that has no cache.
     */
    public final boolean unifiedMemory;
    /**
     * Optional unified second-level cache behind both L1 caches, or null (L1 misses go straight to memory).
     * An L1 miss that hits in L2 costs the L1's {@code missPenalty}; one that also misses in L2 costs the L1
     * penalty plus the L2's {@code missPenalty} (the trip to memory).
     */
    public final CacheConfig secondLevelCache;
    /**
     * Optional unified TLB translating every instruction fetch and data access, or null (no translation cost).
     * Describe it as a cache whose line size is the page size. A TLB miss adds its {@code missPenalty} to the
     * access (a page-table walk); stores are not hidden by a write buffer because translation must finish.
     */
    public final CacheConfig tlb;

    public PipelineConfig() {
        this(ForwardingMode.FULL, true, BranchResolutionStage.EX,
                BranchPolicy.STALL, false, 64);
    }

    public PipelineConfig(ForwardingMode forwardingMode, boolean regFileWritesFirstHalf,
                          BranchResolutionStage branchResolutionStage,
                          BranchPolicy branchPolicy, boolean delaySlotEnabled,
                          int predictorTableSize) {
        this(forwardingMode, regFileWritesFirstHalf, branchResolutionStage, branchPolicy, delaySlotEnabled,
                predictorTableSize, ExecuteLatencies.unit(), null, null, false, null, null);
    }

    public PipelineConfig(ForwardingMode forwardingMode, boolean regFileWritesFirstHalf,
                          BranchResolutionStage branchResolutionStage,
                          BranchPolicy branchPolicy, boolean delaySlotEnabled,
                          int predictorTableSize, ExecuteLatencies latencies,
                          CacheConfig instructionCache, CacheConfig dataCache) {
        this(forwardingMode, regFileWritesFirstHalf, branchResolutionStage, branchPolicy, delaySlotEnabled,
                predictorTableSize, latencies, instructionCache, dataCache, false, null, null);
    }

    public PipelineConfig(ForwardingMode forwardingMode, boolean regFileWritesFirstHalf,
                          BranchResolutionStage branchResolutionStage,
                          BranchPolicy branchPolicy, boolean delaySlotEnabled,
                          int predictorTableSize, ExecuteLatencies latencies,
                          CacheConfig instructionCache, CacheConfig dataCache, boolean unifiedMemory) {
        this(forwardingMode, regFileWritesFirstHalf, branchResolutionStage, branchPolicy, delaySlotEnabled,
                predictorTableSize, latencies, instructionCache, dataCache, unifiedMemory, null, null);
    }

    public PipelineConfig(ForwardingMode forwardingMode, boolean regFileWritesFirstHalf,
                          BranchResolutionStage branchResolutionStage,
                          BranchPolicy branchPolicy, boolean delaySlotEnabled,
                          int predictorTableSize, ExecuteLatencies latencies,
                          CacheConfig instructionCache, CacheConfig dataCache, boolean unifiedMemory,
                          CacheConfig secondLevelCache) {
        this(forwardingMode, regFileWritesFirstHalf, branchResolutionStage, branchPolicy, delaySlotEnabled,
                predictorTableSize, latencies, instructionCache, dataCache, unifiedMemory, secondLevelCache, null);
    }

    public PipelineConfig(ForwardingMode forwardingMode, boolean regFileWritesFirstHalf,
                          BranchResolutionStage branchResolutionStage,
                          BranchPolicy branchPolicy, boolean delaySlotEnabled,
                          int predictorTableSize, ExecuteLatencies latencies,
                          CacheConfig instructionCache, CacheConfig dataCache, boolean unifiedMemory,
                          CacheConfig secondLevelCache, CacheConfig tlb) {
        if (forwardingMode == null || branchResolutionStage == null || branchPolicy == null)
            throw new IllegalArgumentException("pipeline enum options must not be null");
        if (predictorTableSize <= 0) throw new IllegalArgumentException("predictor table size must be positive");
        this.forwardingMode = forwardingMode;
        this.regFileWritesFirstHalf = regFileWritesFirstHalf;
        this.branchResolutionStage = branchResolutionStage;
        this.branchPolicy = branchPolicy;
        this.delaySlotEnabled = delaySlotEnabled;
        this.predictorTableSize = predictorTableSize;
        this.latencies = latencies == null ? ExecuteLatencies.unit() : latencies;
        this.instructionCache = instructionCache;
        this.dataCache = dataCache;
        this.unifiedMemory = unifiedMemory;
        this.secondLevelCache = secondLevelCache;
        this.tlb = tlb;
    }

    public static PipelineConfig defaults() { return new PipelineConfig(); }

    /**
     * A copy with different forwarding / branch handling but the same register-file timing, predictor
     * size, execute latencies and memory system. Design-space sweeps and counterfactuals must use this (not the
     * constructor) so they compare like with like.
     */
    public PipelineConfig derive(ForwardingMode forwarding, BranchResolutionStage stage,
                                 BranchPolicy policy, boolean delaySlot) {
        return derive(forwarding, regFileWritesFirstHalf, stage, policy, delaySlot);
    }

    public PipelineConfig derive(ForwardingMode forwarding, boolean firstHalf, BranchResolutionStage stage,
                                 BranchPolicy policy, boolean delaySlot) {
        return new PipelineConfig(forwarding, firstHalf, stage, policy, delaySlot,
                predictorTableSize, latencies, instructionCache, dataCache, unifiedMemory, secondLevelCache, tlb);
    }

    /** A copy with different execute latencies and caches (null caches mean perfect memory). */
    public PipelineConfig withMemoryModel(ExecuteLatencies newLatencies, CacheConfig icache, CacheConfig dcache) {
        return new PipelineConfig(forwardingMode, regFileWritesFirstHalf, branchResolutionStage, branchPolicy,
                delaySlotEnabled, predictorTableSize, newLatencies, icache, dcache, unifiedMemory, secondLevelCache, tlb);
    }

    /** A copy with the shared single memory port switched on or off. */
    public PipelineConfig withUnifiedMemory(boolean unified) {
        return new PipelineConfig(forwardingMode, regFileWritesFirstHalf, branchResolutionStage, branchPolicy,
                delaySlotEnabled, predictorTableSize, latencies, instructionCache, dataCache, unified, secondLevelCache, tlb);
    }

    /** A copy with a unified L2 cache behind both L1 caches (null removes it). */
    public PipelineConfig withSecondLevelCache(CacheConfig l2) {
        return new PipelineConfig(forwardingMode, regFileWritesFirstHalf, branchResolutionStage, branchPolicy,
                delaySlotEnabled, predictorTableSize, latencies, instructionCache, dataCache, unifiedMemory, l2, tlb);
    }

    /** A copy with a unified TLB (null removes it). */
    public PipelineConfig withTlb(CacheConfig newTlb) {
        return new PipelineConfig(forwardingMode, regFileWritesFirstHalf, branchResolutionStage, branchPolicy,
                delaySlotEnabled, predictorTableSize, latencies, instructionCache, dataCache, unifiedMemory,
                secondLevelCache, newTlb);
    }

    /** True when any option beyond the classic model (multi-cycle ops, caches, ...) is on. */
    public boolean hasExtendedTiming() {
        return !latencies.isUnit() || instructionCache != null || dataCache != null || unifiedMemory
                || secondLevelCache != null || tlb != null;
    }
}
