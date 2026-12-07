package mars.simulator.pipeline.model;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;

import mars.simulator.pipeline.DynamicTraceRecorder;
import mars.simulator.pipeline.InstructionInfo;

/**
 * Headless cycle-by-cycle schedule for a classic five-stage pipeline.
 *
 * <p>The schedule is computed from three exact recurrences over the dynamic trace instead of by
 * stepping a pipeline cycle by cycle. For dynamic instruction {@code i}:
 * <pre>
 *   F[i] = max(D[i-1], redirect[i])     first IF cycle (IF is free once i-1 has entered ID)
 *   D[i] = max(F[i]+1, X[i-1])          first ID cycle (ID is free once i-1 has entered EX)
 *   X[i] = first cycle after D[i] whose preceding ID cycle satisfies every data rule
 * </pre>
 * MEM and WB follow EX back to back, so an instruction retires in cycle {@code X[i]+2}. A control
 * transfer that redirects fetch pushes {@code redirect[]} of the first instruction on the new path
 * to (resolution cycle + 1). Because every cycle beyond N+4 is either a front-end gap
 * ({@code D[i] - X[i-1]}, owned by the redirecting branch) or a data stall (one per cycle the
 * instruction waits in ID, owned by the hazard that held it), cycle attribution is exact and
 * needs no reconciliation step: the per-cause counts always sum to {@code total - (N+4)}.
 *
 * <p><b>Optional extended timing</b> (off by default, in which case everything above is exact and
 * unchanged). An instruction-cache miss lengthens an instruction's IF, which is just a larger front-end gap
 * (cause {@code ICACHE_MISS}). Multi-cycle execute and data-cache misses freeze the whole pipeline: the
 * schedule is first built in "unfrozen" time as described above, then the cycle in which the slow
 * instruction is in EX (or MEM) is repeated once per extra cycle. A uniform freeze cannot change relative
 * timing, so no hazard decision changes, and each repeated cycle is charged once to
 * {@code MULTI_CYCLE} or {@code DCACHE_MISS}, keeping the per-cause counts equal to {@code total - (N+4)}.
 * <p>Beyond that: with <em>overlapped</em> functional units nothing freezes; a late result is modelled by treating
 * the producer as executing later (its "effective" EX cycle), so dependants stall through the ordinary hazard
 * machinery, and a busy non-pipelined unit or a WAW conflict stalls issue ({@code STRUCTURAL} /
 * {@code MULTI_CYCLE}). A shared memory port makes fetch lose cycles to loads/stores in MEM ({@code STRUCTURAL}).
 * An exception aborts the faulting instruction (it never writes a result), flushes younger instructions and
 * redirects fetch to the handler; {@code eret} redirects after decode ({@code EXCEPTION}). Flush bubbles carry
 * the address of the wrong-path instruction that was fetched and squashed.
 * An optional unified L2 sits behind both L1 caches. Not modelled: non-blocking caches and wrong-path I-cache pollution.
 *
 * <p>A fixed-point note on delay slots: when the hardware has a delay slot and the trace contains
 * it, the redirect applies to the instruction <em>after</em> the slot, so the slot hides one cycle
 * of the penalty. A slot that is itself held in ID by a data hazard hides more, because the
 * redirect is then no longer the binding constraint.
 *
 * <p>This is an independent re-derivation of the earlier cycle-stepping engine, validated by
 * {@code test.pipeline.PipelineOracleDifferentialTest}, which compares it against a second,
 * separately written reference on randomized programs over the whole configuration grid.
 */
public final class PipelineSchedule {
    /** One stage cell. A cell with instructionIndex -1 is a bubble. */
    public static final class Cell {
        public final int instructionIndex;
        public final StallCause cause;
        public final int producerIndex;
        public final int consumerIndex;
        public final int register;
        /**
         * For a flush bubble: the address of the wrong-path instruction that the front end had fetched at this
         * point and that was squashed (look it up with {@code trace.statementAt}); null when there is none
         * (a plain stall, or an address with no instruction).
         */
        public final Integer ghostPc;
        Cell(int instructionIndex, StallCause cause, int producerIndex, int consumerIndex, int register) {
            this(instructionIndex, cause, producerIndex, consumerIndex, register, null);
        }
        Cell(int instructionIndex, StallCause cause, int producerIndex, int consumerIndex, int register, Integer ghostPc) {
            this.instructionIndex = instructionIndex;
            this.cause = cause;
            this.producerIndex = producerIndex;
            this.consumerIndex = consumerIndex;
            this.register = register;
            this.ghostPc = ghostPc;
        }
        public boolean isBubble() { return instructionIndex < 0; }
    }

    private static final class Hazard {
        final StallCause cause; final int producer; final int consumer; final int register;
        Hazard(StallCause c, int p, int x, int r) { cause=c; producer=p; consumer=x; register=r; }
    }

    /** A labelled bubble to be drawn once the schedule length is known. */
    private static final class Bubble {
        final int cycle; final int stage; final Cell cell;
        Bubble(int cycle, int stage, Cell cell) { this.cycle = cycle; this.stage = stage; this.cell = cell; }
    }

    private final List<Cell[]> cycles;
    private final PipelineStatistics statistics;

    private final CacheStats instructionCacheStats;
    private final CacheStats dataCacheStats;
    private final CacheStats secondLevelCacheStats;
    private final CacheStats tlbStats;

    private PipelineSchedule(List<Cell[]> cycles, PipelineStatistics statistics,
                             CacheStats instructionCacheStats, CacheStats dataCacheStats, CacheStats secondLevelCacheStats,
                             CacheStats tlbStats) {
        this.secondLevelCacheStats = secondLevelCacheStats;
        this.tlbStats = tlbStats;
        this.cycles = cycles;
        this.statistics = statistics;
        this.instructionCacheStats = instructionCacheStats;
        this.dataCacheStats = dataCacheStats;
    }

    /** Instruction-cache hits/misses, or null when the configuration has no instruction cache. */
    public CacheStats instructionCacheStats() { return instructionCacheStats; }

    /** TLB hits/misses over every fetch and data access, or null when there is no TLB. */
    public CacheStats tlbStats() { return tlbStats; }

    /** L2 hits/misses (its accesses are the L1 misses), or null when there is no second-level cache. */
    public CacheStats secondLevelCacheStats() { return secondLevelCacheStats; }

    /** Data-cache hits/misses, or null when the configuration has no data cache. */
    public CacheStats dataCacheStats() { return dataCacheStats; }

    /** Hit/miss counts of one cache over the trace. */
    public static final class CacheStats {
        public final int hits, misses;
        /** Dirty lines written back (write-back caches only) and lines brought in by the prefetcher. */
        public final int writebacks, prefetches;
        CacheStats(int hits, int misses) { this(hits, misses, 0, 0); }
        CacheStats(int hits, int misses, int writebacks, int prefetches) {
            this.hits = hits; this.misses = misses; this.writebacks = writebacks; this.prefetches = prefetches;
        }
        static CacheStats of(CacheModel model) {
            return model == null ? null : new CacheStats(model.hits(), model.misses(), model.writebacks(), model.prefetches());
        }
        public int accesses() { return hits + misses; }
        public double missRate() { return accesses() == 0 ? 0.0 : (double) misses / accesses(); }
    }

    /** One run of whole-pipeline freeze cycles inserted while a given unfrozen cycle is held. */
    private static final class Freeze {
        final int cycle; final int stage; final StallCause cause; final int instruction; final int cycles;
        Freeze(int cycle, int stage, StallCause cause, int instruction, int cycles) {
            this.cycle = cycle; this.stage = stage; this.cause = cause; this.instruction = instruction; this.cycles = cycles;
        }
    }

    /** Build a schedule; trace instruction indices and cycle numbers are zero-based. */
    public static PipelineSchedule build(DynamicTraceRecorder.TraceResult trace, PipelineConfig config) {
        if (trace == null || config == null) throw new IllegalArgumentException("trace and config are required");
        int n = trace.entries.size();
        InstructionInfo[] infos = new InstructionInfo[n];
        for (int i = 0; i < n; i++) infos[i] = InstructionInfo.analyze(trace.entries.get(i));

        EnumMap<StallCause, Integer> lost = new EnumMap<StallCause, Integer>(StallCause.class);
        for (StallCause cause : StallCause.values()) lost.put(cause, 0);
        if (n == 0) return new PipelineSchedule(new ArrayList<Cell[]>(), new PipelineStatistics(0, 0, lost), null, null, null, null);

        // Per-instruction execute latency (operand-dependent when early-out multiply/divide is on).
        int[] latency = new int[n];
        for (int i = 0; i < n; i++) {
            DynamicTraceRecorder.TraceEntry entry = trace.entries.get(i);
            latency[i] = config.latencies.cyclesFor(infos[i].mnemonic, entry.operandA(), entry.operandB());
        }

        // Control pre-pass. Which instruction redirects fetch, how, and which wrong-path instructions the front end
        // fetched meanwhile depend only on the trace and the configuration, not on timing, so they are decided once
        // here (predictors are trained in program order). The cache pass below needs them for wrong-path fetches.
        int[] ctlKind = new int[n];          // 0 none, 1 branch/jump, 2 exception (abort, eret or syscall trap)
        int[] ctlStage = new int[n];         // for kind 2: the stage the redirect is resolved in (0 ID, 1 EX, 2 MEM)
        int[] ctlPenalty = new int[n];       // for kind 1: cycles lost
        int[] ctlGhostMode = new int[n];     // wrong-path fetch: 0 none, 1 sequential, 2 branch target
        int[] ctlGhostBase = new int[n];     // address of the first wrong-path instruction
        int[] ctlWrongCount = new int[n];    // how many wrong-path instructions were fetched
        boolean[] oneBit = new boolean[config.predictorTableSize];
        byte[] twoBit = new byte[config.predictorTableSize]; // 1 = weakly not taken
        for (int i = 0; i < twoBit.length; i++) twoBit[i] = 1;
        for (int i = 0; i < n; i++) {
            DynamicTraceRecorder.TraceEntry entry = trace.entries.get(i);
            InstructionInfo info = infos[i];
            boolean syscallTrap = config.latencies.syscallTrap && info.isSyscall && i + 1 < n;
            if (entry.raisedException() || info.mnemonic.equals("eret") || syscallTrap) {
                // An exception is detected in EX (overflow, trap, syscall) or MEM (address error); younger
                // instructions are squashed and fetch restarts. eret is resolved in ID like a register jump.
                ctlKind[i] = 2;
                ctlStage[i] = entry.raisedException() ? (info.isLoad || info.isStore ? 2 : 1) : syscallTrap ? 1 : 0;
                ctlGhostMode[i] = 1;
                ctlGhostBase[i] = entry.pc + 4;
                ctlWrongCount[i] = ctlStage[i] + 1;
            } else if (info.isBranch || info.isJump) {
                ctlKind[i] = 1;
                int[] ghost = new int[2];
                ctlPenalty[i] = controlPenalty(i, trace, infos, config, oneBit, twoBit, ghost);
                if (ctlPenalty[i] > 0) { ctlGhostMode[i] = ghost[0]; ctlGhostBase[i] = ghost[1]; ctlWrongCount[i] = ctlPenalty[i]; }
            }
        }

        // Classify every fetch and every load/store against the TLB and caches, in program order. The model is
        // in-order and replays the one path MARS took, so cache state depends only on the recorded access sequence
        // (plus, optionally, the wrong-path fetches that preceded each flush).
        int[] icachePenalty = new int[n];    // fetch delayed by an instruction-cache (and L2) miss
        int[] itlbPenalty = new int[n];      // fetch delayed by a TLB miss
        int[] dcachePenalty = new int[n];    // MEM held by a data-cache (and L2, write-back) miss
        int[] dtlbPenalty = new int[n];      // MEM held by a TLB miss
        CacheModel icache = config.instructionCache == null ? null : new CacheModel(config.instructionCache);
        CacheModel dcache = config.dataCache == null ? null : new CacheModel(config.dataCache);
        CacheModel l2 = config.secondLevelCache == null ? null : new CacheModel(config.secondLevelCache);
        CacheModel tlb = config.tlb == null ? null : new CacheModel(config.tlb);
        boolean wrongPathTouchesICache = icache != null && config.instructionCache.wrongPathFetches;
        for (int i = 0; i < n; i++) {
            DynamicTraceRecorder.TraceEntry entry = trace.entries.get(i);
            if (tlb != null && !tlb.access(entry.pc)) itlbPenalty[i] = config.tlb.missPenalty;
            if (icache != null && icache.access(entry.pc, false) != CacheModel.HIT) {
                icachePenalty[i] = config.instructionCache.missPenalty;
                if (l2 != null && !l2.access(entry.pc)) icachePenalty[i] += config.secondLevelCache.missPenalty;
            }
            if (wrongPathTouchesICache && ctlGhostMode[i] != 0) {
                // The squashed fetches still went through the cache: they may evict useful lines or prefetch ones
                // the correct path needs later. They cost no time of their own.
                for (int k = 0; k < ctlWrongCount[i]; k++) {
                    int address = ctlGhostBase[i] + 4 * k;
                    if (trace.statementAt(address) == null) continue;
                    // touch(): the lines change, the hit/miss statistics (correct-path accesses only) do not
                    if (l2 != null && !icache.wouldHit(address)) l2.touch(address);
                    icache.touch(address);
                }
            }
            if ((infos[i].isLoad || infos[i].isStore) && entry.effectiveMemoryAddress() != null && !entry.raisedException()) {
                int words = isDoubleWord(infos[i].mnemonic) ? 2 : 1;      // ldc1/sdc1 touch two consecutive words
                for (int w = 0; w < words; w++) {
                    int address = entry.effectiveMemoryAddress().intValue() + 4 * w;
                    if (tlb != null && !tlb.access(address)) dtlbPenalty[i] += config.tlb.missPenalty;
                    if (dcache == null) continue;
                    int result = dcache.access(address, infos[i].isStore);
                    if (result == CacheModel.HIT) continue;
                    int penalty = config.dataCache.missPenalty;
                    if (l2 != null && !l2.access(address)) penalty += config.secondLevelCache.missPenalty;
                    if (result == CacheModel.MISS_EVICTED_DIRTY) penalty += config.dataCache.writeBackPenalty;
                    // A write buffer absorbs store misses and write-backs (the line is still allocated); loads wait.
                    if (!(infos[i].isStore && config.dataCache.writeBuffer)) dcachePenalty[i] += penalty;
                }
            }
        }

        int[] F = new int[n], D = new int[n], X = new int[n];
        int[] Xeff = new int[n];                  // EX cycle as dependants see it: X plus an overlapped unit's late-result delay
        int[] redirect = new int[n + 2];          // earliest legal IF cycle caused by a control transfer or exception
        int[] redirectOwner = new int[n + 2];     // the branch/jump/faulting instruction that imposed it
        StallCause[] redirectCause = new StallCause[n + 2];   // CONTROL_FLUSH or EXCEPTION
        int[] ghostMode = new int[n + 2];         // wrong-path fetch behind the redirect: 0 none, else see ghostAddress
        int[] ghostBase = new int[n + 2];         // address of the first wrong-path instruction
        java.util.Arrays.fill(redirectOwner, -1);
        int[] lastWriter = new int[128];          // youngest earlier instruction writing each register
        java.util.Arrays.fill(lastWriter, -1);
        List<Bubble> bubbles = new ArrayList<Bubble>();

        // Shared memory port: IF loses any cycle in which a load/store that goes to memory is in MEM.
        boolean sharedPortAtFetch = config.unifiedMemory && config.instructionCache == null;
        boolean sharedPortAtMem = config.unifiedMemory && config.dataCache == null;
        int[] structDelay = new int[n];
        int[] structBlocker = new int[n];
        java.util.Arrays.fill(structBlocker, -1);
        java.util.BitSet portBusy = new java.util.BitSet();
        java.util.Map<Integer, Integer> portOwner = new java.util.HashMap<Integer, Integer>();

        // Overlapped functional units: dependants wait for the late result; a busy non-pipelined unit blocks issue.
        boolean overlapped = config.latencies.overlapped;
        ExecuteLatencies.Unit[] unit = new ExecuteLatencies.Unit[n];
        int[] overlapExtra = new int[n];
        for (int i = 0; i < n; i++) {
            unit[i] = ExecuteLatencies.unitFor(infos[i].mnemonic);
            if (overlapped && unit[i] != ExecuteLatencies.Unit.NONE) overlapExtra[i] = latency[i] - 1;
        }
        // Per functional unit, per copy: the cycle it becomes free again and the instruction occupying it.
        int[][] unitFree = new int[ExecuteLatencies.Unit.values().length][];
        int[][] unitOwner = new int[ExecuteLatencies.Unit.values().length][];
        for (ExecuteLatencies.Unit u : ExecuteLatencies.Unit.values()) {
            int copies = u == ExecuteLatencies.Unit.NONE ? 1 : config.latencies.unitCount(u);
            unitFree[u.ordinal()] = new int[copies];
            unitOwner[u.ordinal()] = new int[copies];
            java.util.Arrays.fill(unitOwner[u.ordinal()], -1);
        }

        for (int i = 0; i < n; i++) {
            int fetchBase = i == 0 ? 0 : Math.max(D[i - 1], redirect[i]);
            int fetch = fetchBase;
            if (sharedPortAtFetch && i > 0) {
                while (portBusy.get(fetch)) fetch++;
                structDelay[i] = fetch - fetchBase;
                if (structDelay[i] > 0) structBlocker[i] = portOwner.get(Integer.valueOf(fetchBase)).intValue();
            }
            F[i] = fetch;
            // An instruction-cache miss keeps the instruction in IF for extra cycles.
            int fetchDelay = icachePenalty[i] + itlbPenalty[i];
            D[i] = i == 0 ? F[i] + 1 + fetchDelay : Math.max(F[i] + 1 + fetchDelay, X[i - 1]);

            // Front-end gap: ID sat empty because the instruction had not arrived yet. In time order the empty
            // cycles are: the redirect that delayed the fetch, then a lost memory port, then the fetch miss.
            int gapStart = i == 0 ? 1 : X[i - 1];
            int gap = D[i] - gapStart;
            if (gap > 0) {
                int fetchMiss = Math.min(gap, fetchDelay);
                int tlbCycles = Math.min(fetchMiss, itlbPenalty[i]);          // translation comes first, then the cache
                int cacheCycles = fetchMiss - tlbCycles;
                int remaining = gap - fetchMiss;
                int structural = Math.min(remaining, structDelay[i]);
                int control = remaining - structural;
                int owner = redirectOwner[i];
                StallCause redirectKind = redirectCause[i] == null ? StallCause.CONTROL_FLUSH : redirectCause[i];
                for (int k = 0, c = gapStart; c < D[i]; c++, k++) {
                    Cell bubbleCell;
                    if (k < control) {
                        Integer ghost = ghostMode[i] == 0 ? null : ghostAddress(trace, ghostBase[i] + 4 * k);
                        bubbleCell = new Cell(-1, redirectKind, owner, owner, -1, ghost);
                    } else if (k < control + structural) {
                        bubbleCell = cell(-1, StallCause.STRUCTURAL, structBlocker[i], i, -1);
                    } else if (k < control + structural + tlbCycles) {
                        bubbleCell = cell(-1, StallCause.TLB_MISS, i, i, -1);
                    } else {
                        bubbleCell = cell(-1, StallCause.ICACHE_MISS, i, i, -1);
                    }
                    bubbles.add(new Bubble(c, 1, bubbleCell));
                }
                lost.put(StallCause.ICACHE_MISS, lost.get(StallCause.ICACHE_MISS) + cacheCycles);
                lost.put(StallCause.TLB_MISS, lost.get(StallCause.TLB_MISS) + tlbCycles);
                lost.put(StallCause.STRUCTURAL, lost.get(StallCause.STRUCTURAL) + structural);
                lost.put(redirectKind, lost.get(redirectKind) + control);
            }

            // Data stalls: the instruction waits in ID until its operands are legal. The producer
            // stays visible in EX during the stall cycle; the bubble appears in EX one cycle later.
            int t = D[i];
            Hazard hazard;
            while ((hazard = hazardAt(i, t, Xeff, lastWriter, infos, config)) != null
                    || (hazard = overlapHazardAt(i, t, overlapped, config.latencies, overlapExtra, unit, unitFree, unitOwner,
                            Xeff, lastWriter, infos)) != null) {
                bubbles.add(new Bubble(t + 1, 2,
                        cell(-1, hazard.cause, hazard.producer, hazard.consumer, hazard.register)));
                lost.put(hazard.cause, lost.get(hazard.cause) + 1);
                t++;
            }
            X[i] = t + 1;
            Xeff[i] = X[i] + overlapExtra[i];
            if (overlapped && unit[i] != ExecuteLatencies.Unit.NONE && !config.latencies.isPipelined(unit[i])) {
                int[] free = unitFree[unit[i].ordinal()];
                int copy = 0;
                for (int c = 1; c < free.length; c++) if (free[c] < free[copy]) copy = c;
                free[copy] = X[i] + overlapExtra[i] + 1;                    // busy until the operation completes
                unitOwner[unit[i].ordinal()][copy] = i;
            }
            if (sharedPortAtMem && (infos[i].isLoad || infos[i].isStore)) {
                portBusy.set(X[i] + 1);
                portOwner.put(Integer.valueOf(X[i] + 1), Integer.valueOf(i));
            }

            // Control resolution (decided in the pre-pass). j/jal carry their target in the instruction word, so
            // fetch is redirected after decode whatever stage conditional branches resolve in.
            InstructionInfo info = infos[i];
            DynamicTraceRecorder.TraceEntry entry = trace.entries.get(i);
            boolean aborted = entry.raisedException();
            if (ctlKind[i] == 2) {
                int resolveCycle = X[i] - 1 + ctlStage[i];
                if (i + 1 < n && resolveCycle + 1 > redirect[i + 1]) {
                    redirect[i + 1] = resolveCycle + 1;
                    redirectOwner[i + 1] = i;
                    redirectCause[i + 1] = StallCause.EXCEPTION;
                    ghostMode[i + 1] = ctlGhostMode[i];
                    ghostBase[i + 1] = ctlGhostBase[i];
                }
            } else if (ctlKind[i] == 1) {
                boolean directJump = info.isJump && info.reads.isEmpty();
                int resolveStage = directJump ? 0 : config.branchResolutionStage.ordinal(); // ID, EX, MEM
                int resolveCycle = X[i] - 1 + resolveStage;
                if (ctlPenalty[i] > 0) {
                    int successor = i + 1 + hiddenSlots(i, trace, config);
                    if (successor < n && resolveCycle + 1 > redirect[successor]) {
                        redirect[successor] = resolveCycle + 1;
                        redirectOwner[successor] = i;
                        redirectCause[successor] = StallCause.CONTROL_FLUSH;
                        ghostMode[successor] = ctlGhostMode[i];
                        ghostBase[successor] = ctlGhostBase[i];
                    }
                }
            }
            if (!aborted)      // an aborted instruction never writes its result
                for (int register = 1; register < 128; register++)
                    if (info.writes.contains(register)) lastWriter[register] = i;
        }

        // Everything above ran in "unfrozen" time, where every instruction needs one cycle in EX and one in
        // MEM. Multi-cycle execute and data-cache misses hold the WHOLE pipeline, so they simply stretch the
        // unfrozen cycle in which the slow instruction sits in EX (or MEM): that cycle is repeated, with all
        // stages holding their contents, once per extra cycle. Relative timing, and therefore every hazard
        // decision above, is unchanged by a uniform freeze.
        int unfrozenTotal = X[n - 1] + 3;
        List<Freeze> freezes = new ArrayList<Freeze>();
        int[] freezeAt = new int[unfrozenTotal];
        for (int i = 0; i < n; i++) {
            int extraExecute = overlapExtra[i] > 0 || (overlapped && unit[i] != ExecuteLatencies.Unit.NONE)
                    ? 0 : latency[i] - 1;
            if (extraExecute > 0) {
                freezes.add(new Freeze(X[i], 2, StallCause.MULTI_CYCLE, i, extraExecute));
                freezeAt[X[i]] += extraExecute;
                lost.put(StallCause.MULTI_CYCLE, lost.get(StallCause.MULTI_CYCLE) + extraExecute);
            }
            if (dtlbPenalty[i] > 0) {
                freezes.add(new Freeze(X[i] + 1, 3, StallCause.TLB_MISS, i, dtlbPenalty[i]));
                freezeAt[X[i] + 1] += dtlbPenalty[i];
                lost.put(StallCause.TLB_MISS, lost.get(StallCause.TLB_MISS) + dtlbPenalty[i]);
            }
            if (dcachePenalty[i] > 0) {
                freezes.add(new Freeze(X[i] + 1, 3, StallCause.DCACHE_MISS, i, dcachePenalty[i]));
                freezeAt[X[i] + 1] += dcachePenalty[i];
                lost.put(StallCause.DCACHE_MISS, lost.get(StallCause.DCACHE_MISS) + dcachePenalty[i]);
            }
        }
        int total = unfrozenTotal;
        for (int extra : freezeAt) total += extra;

        Cell[] occupant = new Cell[n];
        for (int i = 0; i < n; i++) occupant[i] = new Cell(i, null, -1, -1, -1);
        Cell empty = new Cell(-1, null, -1, -1, -1);
        Cell[][] base = new Cell[unfrozenTotal][5];
        for (Cell[] row : base) java.util.Arrays.fill(row, empty);
        for (int i = 0; i < n; i++) {
            for (int c = F[i]; c < D[i]; c++) base[c][0] = occupant[i];
            for (int c = D[i]; c < X[i]; c++) base[c][1] = occupant[i];
            base[X[i]][2] = occupant[i];
            base[X[i] + 1][3] = occupant[i];
            base[X[i] + 2][4] = occupant[i];
        }
        for (Bubble bubble : bubbles) base[bubble.cycle][bubble.stage] = bubble.cell;

        List<Cell[]> rows = new ArrayList<Cell[]>(total);
        for (int c = 0; c < unfrozenTotal; c++) {
            rows.add(base[c]);
            if (freezeAt[c] == 0) continue;
            // Held copies of this cycle. Labelled bubbles are not repeated (they were already charged once),
            // and each held copy carries exactly one labelled cell: the stalled instruction itself, tagged
            // with why the pipeline is frozen.
            Cell[] held = base[c].clone();
            for (int s = 0; s < 5; s++) if (held[s].isBubble() && held[s].cause != null) held[s] = empty;
            for (Freeze freeze : freezes) {
                if (freeze.cycle != c) continue;
                for (int k = 0; k < freeze.cycles; k++) {
                    Cell[] copy = held.clone();
                    copy[freeze.stage] = cell(freeze.instruction, freeze.cause, freeze.instruction,
                            freeze.instruction, -1);
                    rows.add(copy);
                }
            }
        }

        int accounted = 0;
        for (Integer value : lost.values()) accounted += value;
        if (accounted != total - (n + 4) || rows.size() != total)
            throw new AssertionError("bubble accounting: " + accounted + " != " + (total - (n + 4))
                    + " total=" + total + " rows=" + rows.size() + " n=" + n + " causes=" + lost);
        return new PipelineSchedule(rows, new PipelineStatistics(n, total, lost),
                CacheStats.of(icache), CacheStats.of(dcache), CacheStats.of(l2), CacheStats.of(tlb));
    }

    public int totalCycles() { return cycles.size(); }
    public PipelineStatistics statistics() { return statistics; }
    public Cell cell(int cycle, PipelineStage stage) { return cycles.get(cycle)[stage.ordinal()]; }

    public PipelineStage stageAt(int instructionIndex, int cycle) {
        Cell[] row = cycles.get(cycle);
        for (int s = 0; s < 5; s++) if (row[s].instructionIndex == instructionIndex)
            return PipelineStage.values()[s];
        return PipelineStage.BUBBLE;
    }

    /** The wrong-path address if the program has an instruction there, else null. */
    private static Integer ghostAddress(DynamicTraceRecorder.TraceResult trace, int pc) {
        return trace.statementAt(pc) == null ? null : Integer.valueOf(pc);
    }

    /**
     * Stalls specific to overlapped functional units, evaluated after the ordinary data hazards: the instruction
     * needs a non-pipelined unit that is still busy (structural), or it would write a register before an earlier,
     * slower writer finishes (WAW, which must complete in order).
     */
    private static Hazard overlapHazardAt(int consumer, int cycle, boolean overlapped, ExecuteLatencies latencies,
                                          int[] overlapExtra, ExecuteLatencies.Unit[] unit, int[][] unitFree,
                                          int[][] unitOwner, int[] Xeff, int[] lastWriter, InstructionInfo[] infos) {
        if (!overlapped) return null;
        ExecuteLatencies.Unit u = unit[consumer];
        if (u != ExecuteLatencies.Unit.NONE && !latencies.isPipelined(u)) {
            int[] free = unitFree[u.ordinal()];
            int earliest = 0;                                  // the copy that frees up first
            for (int c = 1; c < free.length; c++) if (free[c] < free[earliest]) earliest = c;
            if (cycle + 1 < free[earliest]) return new Hazard(StallCause.STRUCTURAL, unitOwner[u.ordinal()][earliest], consumer, -1);
        }
        InstructionInfo c = infos[consumer];
        for (int register = 1; register < 128; register++) {
            if (!c.writes.contains(register)) continue;
            int previous = lastWriter[register];
            if (previous >= 0 && overlapExtra[previous] > 0 && cycle + 1 + overlapExtra[consumer] <= Xeff[previous])
                return new Hazard(StallCause.MULTI_CYCLE, previous, consumer, register);
        }
        return null;
    }

    /** ldc1 and sdc1 (and so l.d/s.d) move two consecutive words. */
    private static boolean isDoubleWord(String mnemonic) {
        return mnemonic.equals("ldc1") || mnemonic.equals("sdc1");
    }

    private static Cell cell(int index, StallCause cause, int producer, int consumer, int register) {
        return new Cell(index, cause, producer, consumer, register);
    }

    /** 1 if the hardware has a delay slot and the trace holds the slot after {@code index}. */
    private static int hiddenSlots(int index, DynamicTraceRecorder.TraceResult trace, PipelineConfig config) {
        return config.delaySlotEnabled && trace.delayedBranching && index + 1 < trace.entries.size() ? 1 : 0;
    }

    /**
     * Cycles lost when {@code index} resolves. Conditional branches follow the
     * configured policy (STALL pays on every branch, taken or not; predictors
     * are consulted and trained on every conditional branch). Unconditional
     * jumps are never predicted: j/jal are known after decode (1 cycle), and
     * register jumps wait for their configured resolution stage. A delay slot
     * hides one cycle of any penalty.
     */
    private static int controlPenalty(int index, DynamicTraceRecorder.TraceResult trace, InstructionInfo[] infos,
                                      PipelineConfig config, boolean[] oneBit, byte[] twoBit, int[] ghost) {
        InstructionInfo info = infos[index];
        if (!info.isBranch && !info.isJump) return 0;
        DynamicTraceRecorder.TraceEntry entry = trace.entries.get(index);
        int distance = config.branchResolutionStage.ordinal() + 1;
        int hidden = hiddenSlots(index, trace, config);
        int base;
        int sequential = entry.pc + 4 + 4 * hidden;       // first instruction after the (optional) delay slot
        if (info.isJump) {
            base = info.reads.isEmpty() ? 1 : distance;
            ghost[0] = 1; ghost[1] = sequential;             // fetch runs on sequentially until the jump is known
            return Math.max(0, base - hidden);
        }
        boolean taken = entry.isTaken() != null && entry.isTaken().booleanValue();
        // A taken branch whose target is the very next instruction still fetches the right instruction,
        // so a predictor that guessed "not taken" has not gone wrong; a "taken" guess is right either way.
        boolean needsRedirect = taken && !(entry.target() != null && entry.target().intValue() == entry.pc + 4);
        switch (config.branchPolicy) {
            case STALL:
                base = distance;                              // fetch simply stalls: plain bubbles, no wrong-path fetch
                break;
            case PREDICT_NOT_TAKEN:
                base = needsRedirect ? distance : 0;
                if (needsRedirect) { ghost[0] = 1; ghost[1] = sequential; }
                break;
            default: {
                int slot = (entry.pc >>> 2) % config.predictorTableSize;
                boolean predicted;
                if (config.branchPolicy == PipelineConfig.BranchPolicy.ONE_BIT) {
                    predicted = oneBit[slot];
                    oneBit[slot] = taken;
                } else {
                    predicted = twoBit[slot] >= 2;
                    if (taken && twoBit[slot] < 3) twoBit[slot]++;
                    if (!taken && twoBit[slot] > 0) twoBit[slot]--;
                }
                base = predicted == taken || (!predicted && !needsRedirect) ? 0 : distance;
                if (base > 0 && predicted && entry.target() != null) { ghost[0] = 2; ghost[1] = entry.target().intValue(); }
                else if (base > 0) { ghost[0] = 1; ghost[1] = sequential; }
            }
        }
        return Math.max(0, base - hidden);
    }

    /**
     * Data hazard for {@code consumer} if it leaves ID after cycle {@code cycle}, evaluated against
     * the youngest earlier writer of each register it reads (older writers of the same register are
     * superseded and never matter). The producer's position follows from its EX cycle:
     * EX at {@code cycle}, MEM at {@code cycle-1}, WB at {@code cycle-2}, retired before that.
     */
    private static Hazard hazardAt(int consumer, int cycle, int[] X, int[] lastWriter,
                                   InstructionInfo[] infos, PipelineConfig config) {
        // X here is the producer's *effective* EX cycle: later than its real one for a late-result overlapped op.
        InstructionInfo c = infos[consumer];
        boolean needsInID = (c.isBranch || c.isJump)
                && config.branchResolutionStage == PipelineConfig.BranchResolutionStage.ID;
        boolean full = config.forwardingMode == PipelineConfig.ForwardingMode.FULL;
        boolean none = config.forwardingMode == PipelineConfig.ForwardingMode.NONE;
        for (int register = 1; register < 128; register++) {
            if (!c.reads.contains(register)) continue;
            int producer = lastWriter[register];
            if (producer < 0) continue;
            int stage = 2 + (cycle - X[producer]);   // 2 = EX, 3 = MEM, 4 = WB, 5+ = retired; < 2 = result not computed yet
            if (stage < 2) return new Hazard(StallCause.MULTI_CYCLE, producer, consumer, register);
            if (stage > 4) continue;
            InstructionInfo p = infos[producer];
            StallCause cause = null;
            if (stage == 4) {
                // Producer is in WB while the consumer reads in ID.
                if (!config.regFileWritesFirstHalf && !(needsInID && full))
                    cause = StallCause.RAW_NO_FORWARD;
            } else if (none) {
                cause = StallCause.RAW_NO_FORWARD;
            } else if (needsInID) {
                // Operand needed in ID: an EX producer has no result yet; a load in
                // MEM has no usable data yet; a non-load in MEM is in EX/MEM.
                if (stage == 2 || p.isLoad) cause = StallCause.BRANCH_OPERAND;
            } else if (stage == 2) {
                if (p.isLoad) {
                    boolean storeData = full && c.isStore && c.storeDataRegister == register
                            && c.addressBaseRegister != register;
                    if (!storeData) cause = StallCause.LOAD_USE;
                }
            } else if (!full) { // EX_MEM_ONLY, producer in MEM: needs MEM/WB bypass
                cause = StallCause.RAW_NO_FORWARD;
            }
            if (cause != null) return new Hazard(cause, producer, consumer, register);
        }
        return null;
    }
}
