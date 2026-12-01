package mars.simulator.pipeline.model;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;

import mars.simulator.pipeline.DynamicTraceRecorder;
import mars.simulator.pipeline.InstructionInfo;
import mars.simulator.pipeline.RegSet;

/** Headless cycle-by-cycle schedule for a classic five-stage pipeline. */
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
        Cell[] occupant = new Cell[n];
        for (int i = 0; i < n; i++) {
            infos[i] = InstructionInfo.analyze(trace.entries.get(i).statement);
            occupant[i] = new Cell(i, null, -1, -1, -1);
        }
        Cell empty = new Cell(-1, null, -1, -1, -1);
        List<Cell[]> rows = new ArrayList<Cell[]>();
        int[] pipe = {-1, -1, -1, -1, -1}; // IF, ID, EX, MEM, WB
        int next = 0;
        if (n > 0) pipe[0] = next++;
        int flush = 0;
        int flushOwner = -1;
        Cell pendingBubble = null; // bubble that occupies EX in the cycle after a data stall
        boolean[] oneBit = new boolean[config.predictorTableSize];
        byte[] twoBit = new byte[config.predictorTableSize]; // 1 = weakly not taken
        for (int i = 0; i < twoBit.length; i++) twoBit[i] = 1;
        EnumMap<StallCause, Integer> lost = new EnumMap<StallCause, Integer>(StallCause.class);
        for (StallCause cause : StallCause.values()) lost.put(cause, 0);
        int resolutionIndex = config.branchResolutionStage.ordinal() + 1; // ID=1, EX=2, MEM=3

        int guard = Math.max(20, n * 30 + 20);
        while (next < n || !empty(pipe)) {
            Cell[] row = new Cell[5];
            for (int s = 0; s < 5; s++) row[s] = pipe[s] < 0 ? empty : occupant[pipe[s]];
            if (pipe[2] < 0 && pendingBubble != null) { row[2] = pendingBubble; }
            pendingBubble = null;

            Hazard hazard = pipe[1] < 0 ? null : hazardFor(pipe[1], pipe, infos, config);

            // A branch resolves exactly once, in the cycle it occupies its resolution
            // stage and can move on. A branch stalled in ID by an operand hazard has
            // not resolved yet. Resolution is independent of data stalls on younger
            // instructions (those are squashed if the branch is mispredicted).
            int resolving = pipe[resolutionIndex];
            boolean canResolve = resolving >= 0 && flush == 0 && !(resolutionIndex == 1 && hazard != null);
            int penalty = canResolve ? controlPenalty(resolving, trace, infos, config, oneBit, twoBit) : 0;

            if (penalty > 0) {
                // Squash wrong-path work only: anything younger than the branch's
                // delay slot (if the hardware has one). The slot itself is a
                // correct-path instruction and stays in the pipe.
                int keepUpTo = resolving + hiddenSlots(resolving, trace, config);
                int discarded = 0;
                for (int younger = 0; younger < resolutionIndex; younger++)
                    if (pipe[younger] > keepUpTo) { pipe[younger] = -1; discarded++; row[younger] = empty; }
                next -= discarded;
                pipe[4] = pipe[3]; pipe[3] = pipe[2]; pipe[2] = pipe[1]; pipe[1] = pipe[0];
                flush = penalty - 1;
                flushOwner = resolving;
                row[0] = cell(-1, StallCause.CONTROL_FLUSH, resolving, resolving, -1);
                increment(lost, StallCause.CONTROL_FLUSH);
                pipe[0] = next < n ? next++ : -1;
            } else if (hazard != null) {
                // The producer stays visible in EX this cycle; the bubble appears in
                // EX on the next cycle, which is where a real pipeline shows it.
                pendingBubble = cell(-1, hazard.cause, hazard.producer, hazard.consumer, hazard.register);
                increment(lost, hazard.cause);
                pipe[4] = pipe[3]; pipe[3] = pipe[2]; pipe[2] = -1;
            } else {
                pipe[4] = pipe[3]; pipe[3] = pipe[2]; pipe[2] = pipe[1]; pipe[1] = pipe[0];
                if (flush > 0) {
                    row[1] = cell(-1, StallCause.CONTROL_FLUSH, flushOwner, flushOwner, -1);
                    increment(lost, StallCause.CONTROL_FLUSH);
                    flush--;
                    if (flush == 0) flushOwner = -1;
                }
                pipe[0] = next < n ? next++ : -1;
            }
            rows.add(row);
            if (--guard == 0) throw new IllegalStateException("pipeline schedule did not drain");
        }
        // A bubble created in the final cycles may still be pending; it is pure drain.

        int total = rows.size();
        int accounted = 0;
        for (Integer value : lost.values()) accounted += value;
        int expected = n == 0 ? 0 : total - (n + 4);
        // A flush at the end of a trace can consume a cycle that would otherwise
        // have been pipeline drain. Preserve exact CPI attribution by labeling
        // otherwise-unattributed empty cells in that drain as control flushes.
        if (accounted < expected) {
            int need = expected - accounted;
            for (Cell[] row : rows) for (int s = 0; s < 5 && need > 0; s++) {
                if (row[s].instructionIndex < 0 && row[s].cause == null) {
                    row[s] = cell(-1, StallCause.CONTROL_FLUSH, -1, -1, -1);
                    increment(lost, StallCause.CONTROL_FLUSH);
                    need--;
                }
            }
            accounted = expected;
        }
        if (accounted > expected) {
            // A control-transfer penalty near the end of a trace can overlap
            // mandatory pipeline drain. Those cycles are not CPI loss beyond
            // N+4, so remove their attribution while retaining the bubble.
            for (int rowIndex = rows.size() - 1; rowIndex >= 0 && accounted > expected; rowIndex--)
                for (int stage = 4; stage >= 0 && accounted > expected; stage--) {
                    Cell old = rows.get(rowIndex)[stage];
                    if (old.cause == StallCause.CONTROL_FLUSH) {
                        rows.get(rowIndex)[stage] = cell(-1, null, old.producerIndex, old.consumerIndex, old.register);
                        lost.put(StallCause.CONTROL_FLUSH, lost.get(StallCause.CONTROL_FLUSH) - 1);
                        accounted--;
                    }
                }
        }
        if (accounted != expected)
            throw new AssertionError("bubble accounting: " + accounted + " != " + expected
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
    private static boolean empty(int[] pipe) { for (int value : pipe) if (value >= 0) return false; return true; }
    private static void increment(EnumMap<StallCause, Integer> map, StallCause cause) {
        map.put(cause, map.get(cause) + 1);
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
     * Data hazard for the instruction in ID against the youngest in-flight
     * writer of each register it reads (older writers of the same register are
     * superseded and never matter). pipe[2..4] are EX, MEM, WB.
     */
    private static Hazard hazardFor(int consumer, int[] pipe, InstructionInfo[] infos, PipelineConfig config) {
        InstructionInfo c = infos[consumer];
        boolean needsInID = (c.isBranch || c.isJump)
                && config.branchResolutionStage == PipelineConfig.BranchResolutionStage.ID;
        boolean full = config.forwardingMode == PipelineConfig.ForwardingMode.FULL;
        boolean none = config.forwardingMode == PipelineConfig.ForwardingMode.NONE;
        for (int register = 1; register < 128; register++) {
            if (!c.reads.contains(register)) continue;
            for (int stage = 2; stage <= 4; stage++) {
                int producer = pipe[stage];
                if (producer < 0 || !infos[producer].writes.contains(register)) continue;
                InstructionInfo p = infos[producer];
                // Youngest writer found: decide and stop looking at older ones.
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
                break;
            }
        }
        return null;
    }
}
