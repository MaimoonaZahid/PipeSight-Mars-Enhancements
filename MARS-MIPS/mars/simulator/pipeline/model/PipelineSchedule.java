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
        Cell(int instructionIndex, StallCause cause, int producerIndex, int consumerIndex, int register) {
            this.instructionIndex = instructionIndex;
            this.cause = cause;
            this.producerIndex = producerIndex;
            this.consumerIndex = consumerIndex;
            this.register = register;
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

    private PipelineSchedule(List<Cell[]> cycles, PipelineStatistics statistics) {
        this.cycles = cycles;
        this.statistics = statistics;
    }

    /** Build a schedule; trace instruction indices and cycle numbers are zero-based. */
    public static PipelineSchedule build(DynamicTraceRecorder.TraceResult trace, PipelineConfig config) {
        if (trace == null || config == null) throw new IllegalArgumentException("trace and config are required");
        int n = trace.entries.size();
        InstructionInfo[] infos = new InstructionInfo[n];
        for (int i = 0; i < n; i++) infos[i] = InstructionInfo.analyze(trace.entries.get(i).statement);

        EnumMap<StallCause, Integer> lost = new EnumMap<StallCause, Integer>(StallCause.class);
        for (StallCause cause : StallCause.values()) lost.put(cause, 0);
        if (n == 0) return new PipelineSchedule(new ArrayList<Cell[]>(), new PipelineStatistics(0, 0, lost));

        int[] F = new int[n], D = new int[n], X = new int[n];
        int[] redirect = new int[n + 2];          // earliest legal IF cycle caused by a control transfer
        int[] redirectOwner = new int[n + 2];     // the branch/jump that imposed it
        java.util.Arrays.fill(redirectOwner, -1);
        int[] lastWriter = new int[128];          // youngest earlier instruction writing each register
        java.util.Arrays.fill(lastWriter, -1);
        boolean[] oneBit = new boolean[config.predictorTableSize];
        byte[] twoBit = new byte[config.predictorTableSize]; // 1 = weakly not taken
        for (int i = 0; i < twoBit.length; i++) twoBit[i] = 1;
        List<Bubble> bubbles = new ArrayList<Bubble>();

        for (int i = 0; i < n; i++) {
            F[i] = i == 0 ? 0 : Math.max(D[i - 1], redirect[i]);
            D[i] = i == 0 ? F[i] + 1 : Math.max(F[i] + 1, X[i - 1]);

            // Front-end gap: ID sat empty because the redirected fetch had not arrived yet.
            if (i > 0 && D[i] > X[i - 1]) {
                int owner = redirectOwner[i];
                for (int c = X[i - 1]; c < D[i]; c++)
                    bubbles.add(new Bubble(c, 1, cell(-1, StallCause.CONTROL_FLUSH, owner, owner, -1)));
                lost.put(StallCause.CONTROL_FLUSH, lost.get(StallCause.CONTROL_FLUSH) + D[i] - X[i - 1]);
            }

            // Data stalls: the instruction waits in ID until its operands are legal. The producer
            // stays visible in EX during the stall cycle; the bubble appears in EX one cycle later.
            int t = D[i];
            Hazard hazard;
            while ((hazard = hazardAt(i, t, X, lastWriter, infos, config)) != null) {
                bubbles.add(new Bubble(t + 1, 2,
                        cell(-1, hazard.cause, hazard.producer, hazard.consumer, hazard.register)));
                lost.put(hazard.cause, lost.get(hazard.cause) + 1);
                t++;
            }
            X[i] = t + 1;

            // Control resolution. j/jal carry their target in the instruction word, so fetch is
            // redirected after decode whatever stage conditional branches resolve in.
            InstructionInfo info = infos[i];
            if (info.isBranch || info.isJump) {
                boolean directJump = info.isJump && info.reads.isEmpty();
                int resolveStage = directJump ? 0 : config.branchResolutionStage.ordinal(); // ID, EX, MEM
                int resolveCycle = X[i] - 1 + resolveStage;
                int penalty = controlPenalty(i, trace, infos, config, oneBit, twoBit);
                if (penalty > 0) {
                    int successor = i + 1 + hiddenSlots(i, trace, config);
                    if (successor < n && resolveCycle + 1 > redirect[successor]) {
                        redirect[successor] = resolveCycle + 1;
                        redirectOwner[successor] = i;
                    }
                }
            }
            for (int register = 1; register < 128; register++)
                if (info.writes.contains(register)) lastWriter[register] = i;
        }

        int total = X[n - 1] + 3;
        Cell[] occupant = new Cell[n];
        for (int i = 0; i < n; i++) occupant[i] = new Cell(i, null, -1, -1, -1);
        Cell empty = new Cell(-1, null, -1, -1, -1);
        List<Cell[]> rows = new ArrayList<Cell[]>(total);
        for (int c = 0; c < total; c++) {
            Cell[] row = new Cell[5];
            java.util.Arrays.fill(row, empty);
            rows.add(row);
        }
        for (int i = 0; i < n; i++) {
            for (int c = F[i]; c < D[i]; c++) rows.get(c)[0] = occupant[i];
            for (int c = D[i]; c < X[i]; c++) rows.get(c)[1] = occupant[i];
            rows.get(X[i])[2] = occupant[i];
            rows.get(X[i] + 1)[3] = occupant[i];
            rows.get(X[i] + 2)[4] = occupant[i];
        }
        for (Bubble bubble : bubbles) rows.get(bubble.cycle)[bubble.stage] = bubble.cell;

        int accounted = 0;
        for (Integer value : lost.values()) accounted += value;
        if (accounted != total - (n + 4))
            throw new AssertionError("bubble accounting: " + accounted + " != " + (total - (n + 4))
                    + " total=" + total + " n=" + n + " causes=" + lost);
        return new PipelineSchedule(rows, new PipelineStatistics(n, total, lost));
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
                                      PipelineConfig config, boolean[] oneBit, byte[] twoBit) {
        InstructionInfo info = infos[index];
        if (!info.isBranch && !info.isJump) return 0;
        DynamicTraceRecorder.TraceEntry entry = trace.entries.get(index);
        int distance = config.branchResolutionStage.ordinal() + 1;
        int hidden = hiddenSlots(index, trace, config);
        int base;
        if (info.isJump) {
            base = info.reads.isEmpty() ? 1 : distance;
            return Math.max(0, base - hidden);
        }
        boolean taken = entry.isTaken() != null && entry.isTaken().booleanValue();
        switch (config.branchPolicy) {
            case STALL:
                base = distance;
                break;
            case PREDICT_NOT_TAKEN:
                base = taken ? distance : 0;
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
                base = predicted == taken ? 0 : distance;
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
        InstructionInfo c = infos[consumer];
        boolean needsInID = (c.isBranch || c.isJump)
                && config.branchResolutionStage == PipelineConfig.BranchResolutionStage.ID;
        boolean full = config.forwardingMode == PipelineConfig.ForwardingMode.FULL;
        boolean none = config.forwardingMode == PipelineConfig.ForwardingMode.NONE;
        for (int register = 1; register < 128; register++) {
            if (!c.reads.contains(register)) continue;
            int producer = lastWriter[register];
            if (producer < 0) continue;
            int stage = 2 + (cycle - X[producer]);   // 2 = EX, 3 = MEM, 4 = WB, 5+ = retired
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
