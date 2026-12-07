package test.pipeline;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import mars.Globals;
import mars.simulator.pipeline.DynamicTraceRecorder;
import mars.simulator.pipeline.PipelineSamples;
import mars.simulator.pipeline.model.CacheConfig;
import mars.simulator.pipeline.model.ExecuteLatencies;
import mars.simulator.pipeline.model.HazardExplainer;
import mars.simulator.pipeline.model.HazardExplanation;
import mars.simulator.pipeline.model.PipelineAttribution;
import mars.simulator.pipeline.model.PipelineConfig;
import mars.simulator.pipeline.model.PipelineSchedule;
import mars.simulator.pipeline.model.PipelineStage;
import mars.simulator.pipeline.model.StallCause;

/**
 * Tests for wrong-path (squashed fetch) tracking, the shared memory port, exceptions, overlapped functional
 * units, syscall latency and the write buffer. Expected cycle counts are derived by hand from the model's rules.
 */
public class RealismTest {
    private static final String HANDLER = ".ktext 0x80000180\n mfc0 $k0,$14\n addiu $k0,$k0,4\n mtc0 $k0,$14\n eret\n";
    private static final CacheConfig TWO_WAY = new CacheConfig(256, 16, 2, 10);

    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        Globals.initialize(false);
        Globals.getSettings().setDelayedBranchingEnabledNonPersistent(false);

        wrongPathFetchIsTracked();
        sharedMemoryPortCostsFetchCycles();
        overflowExceptionFlushesAndAbortsTheInstruction();
        addressErrorIsDetectedLaterThanOverflow();
        overlappedUnitsOnlyStallDependants();
        overlappedUnitBusyAndWawStalls();
        syscallLatencyHoldsThePipeline();
        writeBufferHidesStoreMisses();
        secondLevelCacheTurnsConflictMissesIntoCheapHits();
        overlappedIsBetweenIdealAndBlockingOnEverySample();
        everythingStaysConsistentAcrossLayers();
        System.out.println("RealismTest: PASS");
    }

    // ---------------------------------------------------------------- wrong-path fetch
    static void wrongPathFetchIsTracked() throws Exception {
        String asm = ".text\nmain: li $t0,1\n beq $t0,$t0,T\n addiu $t1,$zero,11\n addiu $t2,$zero,22\nT: li $v0,10\n syscall\n";
        DynamicTraceRecorder.TraceResult trace = ExtendedTimingTest.record(asm, null);
        int beqPc = trace.entries.get(1).pc;

        // Predict-not-taken fetches the fall-through while the branch is unresolved (2 cycles in EX): both squashed.
        List<Integer> ghosts = flushGhosts(PipelineSchedule.build(trace, ExtendedTimingTest.cfg(PipelineConfig.BranchPolicy.PREDICT_NOT_TAKEN)));
        check(ghosts.size() == 2, "two squashed fetches, got " + ghosts);
        check(ghosts.get(0).intValue() == beqPc + 4 && ghosts.get(1).intValue() == beqPc + 8, "the fall-through instructions: " + ghosts);
        check(trace.statementAt(ghosts.get(0).intValue()) != null && trace.statementAt(ghosts.get(1).intValue()) != null, "they can be looked up");
        // STALL never fetches past the branch, so its flush bubbles are plain stalls.
        check(flushGhosts(PipelineSchedule.build(trace, ExtendedTimingTest.cfg(PipelineConfig.BranchPolicy.STALL))).isEmpty(),
                "STALL has no wrong-path fetch");
        // The explanation names what was squashed.
        PipelineConfig pnt = ExtendedTimingTest.cfg(PipelineConfig.BranchPolicy.PREDICT_NOT_TAKEN);
        boolean named = false;
        for (HazardExplanation e : HazardExplainer.explain(trace, PipelineSchedule.build(trace, pnt), pnt))
            if (e.hazardType == StallCause.CONTROL_FLUSH && e.summary.contains("Squashed wrong-path fetch")) named = true;
        check(named, "the flush explanation lists the squashed instructions");

        // A jump always fetches sequentially (the target is unknown until decode), under any policy.
        DynamicTraceRecorder.TraceResult jump = ExtendedTimingTest.record(".text\nmain: j T\n addiu $t1,$zero,1\nT: li $v0,10\n syscall\n", null);
        List<Integer> jg = flushGhosts(PipelineSchedule.build(jump, ExtendedTimingTest.cfg(PipelineConfig.BranchPolicy.STALL)));
        check(jg.size() == 1 && jg.get(0).intValue() == jump.entries.get(0).pc + 4, "j squashes the next sequential instruction: " + jg);

        // A 1-bit predictor: iteration 1 predicted not-taken but taken (squash fall-through); the exit is predicted
        // taken but falls through (squash the branch TARGET, the loop body).
        String loop = ".text\nmain: li $t0,3\nL: addiu $t0,$t0,-1\n bne $t0,$zero,L\n li $v0,10\n syscall\n";
        DynamicTraceRecorder.TraceResult lt = ExtendedTimingTest.record(loop, null);
        int bnePc = lt.entries.get(2).pc, bodyPc = lt.entries.get(1).pc;
        List<Integer> lg = flushGhosts(PipelineSchedule.build(lt, ExtendedTimingTest.cfg(PipelineConfig.BranchPolicy.ONE_BIT)));
        check(lg.size() == 4, "two mispredictions x 2 cycles: " + lg);
        check(lg.get(0).intValue() == bnePc + 4 && lg.get(2).intValue() == bodyPc, "fall-through first, then the target path: " + lg);
    }

    static List<Integer> flushGhosts(PipelineSchedule s) {
        List<Integer> ghosts = new ArrayList<Integer>();
        for (int c = 0; c < s.totalCycles(); c++) for (PipelineStage st : PipelineStage.values())
            if (st != PipelineStage.BUBBLE && s.cell(c, st).cause == StallCause.CONTROL_FLUSH && s.cell(c, st).ghostPc != null)
                ghosts.add(s.cell(c, st).ghostPc);
        return ghosts;
    }

    // ---------------------------------------------------------------- shared memory port
    static void sharedMemoryPortCostsFetchCycles() throws Exception {
        String asm = ".data\narr: .word 1,2,3,4\n.text\nmain: la $t0,arr\n lw $t1,0($t0)\n lw $t2,4($t0)\n lw $t3,8($t0)\n lw $t4,12($t0)\n"
                + " addiu $s0,$s0,1\n addiu $s1,$s1,1\n addiu $s2,$s2,1\n addiu $s3,$s3,1\n addiu $s4,$s4,1\n addiu $s5,$s5,1\n li $v0,10\n syscall\n";
        DynamicTraceRecorder.TraceResult trace = ExtendedTimingTest.record(asm, null);
        PipelineConfig base = ExtendedTimingTest.cfg(PipelineConfig.BranchPolicy.STALL);
        PipelineSchedule ideal = PipelineSchedule.build(trace, base);
        PipelineSchedule shared = PipelineSchedule.build(trace, base.withUnifiedMemory(true));
        // Each load steals exactly one fetch cycle from the instruction three places behind it.
        check(lost(shared, StallCause.STRUCTURAL) == 4, "4 loads steal 4 fetch cycles, got " + lost(shared, StallCause.STRUCTURAL));
        check(shared.totalCycles() == ideal.totalCycles() + 4, "total grows by exactly the structural cycles");
        // The blocker named in the bubble is the load that owns the port.
        for (int c = 0; c < shared.totalCycles(); c++) for (PipelineStage st : PipelineStage.values()) {
            if (st == PipelineStage.BUBBLE) continue;
            PipelineSchedule.Cell cell = shared.cell(c, st);
            if (cell.cause == StallCause.STRUCTURAL)
                check(cell.producerIndex >= 0 && trace.entries.get(cell.producerIndex).statement.getInstruction().getName().equals("lw"),
                        "the port is owned by a load");
        }
        // Only accesses that reach memory use the port: with a data cache the loads hit/miss in the cache instead.
        check(lost(PipelineSchedule.build(trace, base.withMemoryModel(ExecuteLatencies.unit(), null, TWO_WAY).withUnifiedMemory(true)),
                StallCause.STRUCTURAL) == 0, "a data cache takes the loads off the shared port");
        check(lost(PipelineSchedule.build(trace, base.withMemoryModel(ExecuteLatencies.unit(), TWO_WAY, null).withUnifiedMemory(true)),
                StallCause.STRUCTURAL) == 0, "an instruction cache takes fetch off the shared port");
        // A program with no loads/stores is unaffected.
        DynamicTraceRecorder.TraceResult plain = ExtendedTimingTest.record(".text\nmain: addiu $t0,$t0,1\n addiu $t0,$t0,1\n li $v0,10\n syscall\n", null);
        check(PipelineSchedule.build(plain, base.withUnifiedMemory(true)).totalCycles() == PipelineSchedule.build(plain, base).totalCycles(),
                "no memory operations, no contention");
    }

    // ---------------------------------------------------------------- exceptions
    static void overflowExceptionFlushesAndAbortsTheInstruction() throws Exception {
        String asm = ".text\nmain: li $t0,0x7fffffff\n add $t1,$t0,$t0\n li $t2,5\n li $v0,10\n syscall\n" + HANDLER;
        DynamicTraceRecorder.TraceResult trace = ExtendedTimingTest.record(asm, null);
        check(trace.completed && trace.exception == null, "handler returns and the program finishes: " + trace.incompleteReason());
        int handlerFetches = 0;
        for (DynamicTraceRecorder.TraceEntry e : trace.entries) if (e.pc == 0x80000180) handlerFetches++;
        check(handlerFetches == 1, "MARS's existence probe of the handler is not counted as an instruction, saw " + handlerFetches);
        check(trace.entries.size() == 10, "lui ori add + 4 handler + li li syscall, got " + trace.entries.size());
        check(trace.entries.get(2).raisedException() && !trace.entries.get(1).raisedException(), "only the add raised the exception");

        PipelineConfig cfg = ExtendedTimingTest.cfg(PipelineConfig.BranchPolicy.STALL);
        PipelineSchedule s = PipelineSchedule.build(trace, cfg);
        // add is detected in EX: fetch restarts 2 cycles late; eret is resolved in ID: 1 cycle.
        check(lost(s, StallCause.EXCEPTION) == 3, "2 (overflow) + 1 (eret) lost cycles, got " + lost(s, StallCause.EXCEPTION));
        check(s.totalCycles() == trace.entries.size() + 4 + 3, "no other hazards: " + s.totalCycles());
        boolean sawAbort = false, sawEret = false;
        for (HazardExplanation e : HazardExplainer.explain(trace, s, cfg)) if (e.hazardType == StallCause.EXCEPTION) {
            if (e.summary.contains("raised an exception")) sawAbort = true;
            if (e.summary.contains("returns from the exception handler")) sawEret = true;
        }
        check(sawAbort && sawEret, "both the entry and the return are explained");

        // The aborted add must not be anyone's producer: with no forwarding a reader of $t1 right after it would
        // otherwise stall on a result that was never written.
        mars.MIPSprogram pair = ExtendedTimingTest.assemble(".text\nmain: add $t1,$t0,$t0\n addu $t2,$t1,$t1\n");
        mars.ProgramStatement faulting = (mars.ProgramStatement) pair.getMachineList().get(0);
        mars.ProgramStatement reader = (mars.ProgramStatement) pair.getMachineList().get(1);      // reads $t1
        PipelineConfig none = new PipelineConfig(PipelineConfig.ForwardingMode.NONE, false, PipelineConfig.BranchResolutionStage.EX,
                PipelineConfig.BranchPolicy.STALL, false, 64);
        List<DynamicTraceRecorder.TraceEntry> normal = new ArrayList<DynamicTraceRecorder.TraceEntry>();
        normal.add(DynamicTraceRecorder.TraceEntry.synthetic(1, 0, faulting, false, null, null));
        normal.add(DynamicTraceRecorder.TraceEntry.synthetic(2, 4, reader, false, null, null));
        check(lost(PipelineSchedule.build(DynamicTraceRecorder.TraceResult.synthetic(normal), none), StallCause.RAW_NO_FORWARD) > 0,
                "control: without an exception the reader waits for $t1");
        List<DynamicTraceRecorder.TraceEntry> synthetic = new ArrayList<DynamicTraceRecorder.TraceEntry>();
        synthetic.add(DynamicTraceRecorder.TraceEntry.synthetic(1, 0, faulting, false, null, null).withException());
        synthetic.add(DynamicTraceRecorder.TraceEntry.synthetic(2, 4, reader, false, null, null));
        PipelineSchedule aborted = PipelineSchedule.build(DynamicTraceRecorder.TraceResult.synthetic(synthetic), none);
        check(lost(aborted, StallCause.RAW_NO_FORWARD) == 0, "an aborted instruction produces no value");
    }

    static void addressErrorIsDetectedLaterThanOverflow() throws Exception {
        String asm = ".text\nmain: lw $t1,1($zero)\n li $t2,5\n li $v0,10\n syscall\n" + HANDLER;
        DynamicTraceRecorder.TraceResult trace = ExtendedTimingTest.record(asm, null);
        check(trace.entries.get(0).raisedException(), "unaligned lw raises an exception");
        PipelineSchedule s = PipelineSchedule.build(trace, ExtendedTimingTest.cfg(PipelineConfig.BranchPolicy.STALL));
        check(lost(s, StallCause.EXCEPTION) == 4, "3 (found in MEM) + 1 (eret) lost cycles, got " + lost(s, StallCause.EXCEPTION));
    }

    // ---------------------------------------------------------------- overlapped functional units
    static void overlappedUnitsOnlyStallDependants() throws Exception {
        PipelineConfig base = ExtendedTimingTest.cfg(PipelineConfig.BranchPolicy.STALL);
        PipelineConfig blocking = base.withMemoryModel(ExecuteLatencies.textbook(), null, null);          // mul = 4
        PipelineConfig overlapped = base.withMemoryModel(ExecuteLatencies.textbookOverlapped(), null, null);

        // Independent work after a multiply: blocking pays 3 cycles, overlapped pays nothing.
        DynamicTraceRecorder.TraceResult independent = ExtendedTimingTest.record(
                ".text\nmain: mult $t0,$t1\n addiu $t3,$t3,1\n addiu $t4,$t4,1\n addiu $t5,$t5,1\n li $v0,10\n syscall\n", null);
        int ideal = PipelineSchedule.build(independent, base).totalCycles();
        check(PipelineSchedule.build(independent, blocking).totalCycles() == ideal + 3, "blocking holds the pipeline for 3 cycles");
        check(PipelineSchedule.build(independent, overlapped).totalCycles() == ideal, "overlapped hides the whole multiply");

        // mflo needs LO 4 cycles after the mult issues; two independent instructions fill 2 of the 3 spare cycles' worth,
        // so mflo (which would issue 3 cycles after the mult) waits exactly 1.
        DynamicTraceRecorder.TraceResult dependent = ExtendedTimingTest.record(
                ".text\nmain: mult $t0,$t1\n addiu $t3,$t3,1\n addiu $t4,$t4,1\n mflo $t2\n li $v0,10\n syscall\n", null);
        PipelineSchedule s = PipelineSchedule.build(dependent, overlapped);
        check(lost(s, StallCause.MULTI_CYCLE) == 1 && s.totalCycles() == PipelineSchedule.build(dependent, base).totalCycles() + 1,
                "mflo waits 1 cycle, got " + lost(s, StallCause.MULTI_CYCLE));
        // Back to back, mflo waits the full 3.
        DynamicTraceRecorder.TraceResult adjacent = ExtendedTimingTest.record(".text\nmain: mult $t0,$t1\n mflo $t2\n li $v0,10\n syscall\n", null);
        check(lost(PipelineSchedule.build(adjacent, overlapped), StallCause.MULTI_CYCLE) == 3, "adjacent mflo waits 3");
        boolean raw = false;
        for (HazardExplanation e : HazardExplainer.explain(adjacent, PipelineSchedule.build(adjacent, overlapped), overlapped))
            if (e.hazardType == StallCause.MULTI_CYCLE && e.summary.contains("still running in a multi-cycle unit")) raw = true;
        check(raw, "the stall is explained as waiting for a late result, not as a held pipeline");

        // FP: independent adds flow through the pipelined adder; a dependent consumer waits for the multiplier.
        DynamicTraceRecorder.TraceResult fpIndependent = ExtendedTimingTest.record(
                ".text\nmain: add.d $f0,$f2,$f4\n add.d $f6,$f8,$f10\n add.d $f12,$f14,$f16\n li $v0,10\n syscall\n", null);
        check(lost(PipelineSchedule.build(fpIndependent, overlapped), StallCause.MULTI_CYCLE) == 0
                && lost(PipelineSchedule.build(fpIndependent, overlapped), StallCause.STRUCTURAL) == 0, "the FP adder is pipelined");
        DynamicTraceRecorder.TraceResult fpDependent = ExtendedTimingTest.record(
                ".text\nmain: mul.d $f0,$f2,$f4\n add.d $f6,$f0,$f0\n li $v0,10\n syscall\n", null);
        check(lost(PipelineSchedule.build(fpDependent, overlapped), StallCause.MULTI_CYCLE) == 3, "mul.d result (4 cycles) is 3 cycles late");
    }

    static void overlappedUnitBusyAndWawStalls() throws Exception {
        PipelineConfig base = ExtendedTimingTest.cfg(PipelineConfig.BranchPolicy.STALL);
        PipelineConfig overlapped = base.withMemoryModel(ExecuteLatencies.textbookOverlapped(), null, null);
        // The integer multiplier is not pipelined: a second mult waits until the first completes (4 cycles apart => 3 lost).
        DynamicTraceRecorder.TraceResult twoMults = ExtendedTimingTest.record(".text\nmain: mult $t0,$t1\n mult $t2,$t3\n li $v0,10\n syscall\n", null);
        PipelineSchedule s = PipelineSchedule.build(twoMults, overlapped);
        check(lost(s, StallCause.STRUCTURAL) == 3, "second mult waits for the busy unit, got " + lost(s, StallCause.STRUCTURAL));
        boolean named = false;
        for (HazardExplanation e : HazardExplainer.explain(twoMults, s, overlapped))
            if (e.hazardType == StallCause.STRUCTURAL && e.summary.contains("non-pipelined functional unit")) named = true;
        check(named, "the structural stall is explained");

        // WAW: div.d (12 cycles) writes $f0; a following add.d (2 cycles) to the same register would finish first.
        // It must issue so it completes after: 10 lost cycles.
        DynamicTraceRecorder.TraceResult waw = ExtendedTimingTest.record(
                ".text\nmain: div.d $f0,$f2,$f4\n add.d $f0,$f6,$f8\n li $v0,10\n syscall\n", null);
        PipelineSchedule w = PipelineSchedule.build(waw, overlapped);
        check(lost(w, StallCause.MULTI_CYCLE) == 10, "WAW wait, got " + lost(w, StallCause.MULTI_CYCLE));
        boolean wawText = false;
        for (HazardExplanation e : HazardExplainer.explain(waw, w, overlapped))
            if (e.hazardType == StallCause.MULTI_CYCLE && e.summary.contains("WAW")) wawText = true;
        check(wawText, "the WAW stall is labelled as such");
    }

    // ---------------------------------------------------------------- syscall latency and write buffer
    static void syscallLatencyHoldsThePipeline() throws Exception {
        String asm = ".text\nmain: li $v0,1\n li $a0,7\n syscall\n li $v0,1\n li $a0,8\n syscall\n li $v0,10\n syscall\n";
        DynamicTraceRecorder.TraceResult trace = ExtendedTimingTest.record(asm, null);
        PipelineConfig base = ExtendedTimingTest.cfg(PipelineConfig.BranchPolicy.STALL);
        PipelineSchedule slow = PipelineSchedule.build(trace, base.withMemoryModel(ExecuteLatencies.unit().withSyscall(20), null, null));
        check(lost(slow, StallCause.MULTI_CYCLE) == 3 * 19 && slow.totalCycles() == PipelineSchedule.build(trace, base).totalCycles() + 57,
                "three syscalls hold the pipeline for 19 extra cycles each, got " + lost(slow, StallCause.MULTI_CYCLE));
        // Even with overlapped functional units a syscall still holds the pipeline.
        PipelineSchedule slowOverlap = PipelineSchedule.build(trace, base.withMemoryModel(ExecuteLatencies.textbookOverlapped().withSyscall(20), null, null));
        check(lost(slowOverlap, StallCause.MULTI_CYCLE) == 57, "syscall latency is blocking in overlapped mode too");
    }

    static void writeBufferHidesStoreMisses() throws Exception {
        String asm = ".data\narr: .space 128\n.text\nmain: la $t0,arr\n sw $t1,0($t0)\n sw $t1,32($t0)\n sw $t1,64($t0)\n lw $t2,0($t0)\n lw $t3,96($t0)\n li $v0,10\n syscall\n";
        DynamicTraceRecorder.TraceResult trace = ExtendedTimingTest.record(asm, null);
        PipelineConfig base = ExtendedTimingTest.cfg(PipelineConfig.BranchPolicy.STALL);
        PipelineSchedule plain = PipelineSchedule.build(trace, base.withMemoryModel(ExecuteLatencies.unit(), null, new CacheConfig(256, 16, 2, 10)));
        PipelineSchedule buffered = PipelineSchedule.build(trace, base.withMemoryModel(ExecuteLatencies.unit(), null, new CacheConfig(256, 16, 2, 10, true)));
        // sw 0, 32, 64 and lw 96 are cold misses; lw 0 hits the line the first store allocated.
        check(plain.dataCacheStats().misses == 4 && plain.dataCacheStats().hits == 1, "cache behaviour: " + plain.dataCacheStats().misses + " misses");
        check(buffered.dataCacheStats().misses == 4, "the write buffer does not change which accesses miss");
        check(lost(plain, StallCause.DCACHE_MISS) == 40, "every miss stalls without a write buffer");
        check(lost(buffered, StallCause.DCACHE_MISS) == 10, "only the load miss stalls with a write buffer, got " + lost(buffered, StallCause.DCACHE_MISS));
    }

    static void secondLevelCacheTurnsConflictMissesIntoCheapHits() throws Exception {
        // 64 B direct-mapped L1 (4 sets x 16 B): addresses 0 and 64 conflict. 256 B 2-way L2: they coexist.
        String asm = ".data\narr: .space 128\n.text\nmain: la $t0,arr\n lw $t1,0($t0)\n lw $t2,64($t0)\n lw $t3,0($t0)\n li $v0,10\n syscall\n";
        DynamicTraceRecorder.TraceResult trace = ExtendedTimingTest.record(asm, null);
        PipelineConfig l1Only = ExtendedTimingTest.cfg(PipelineConfig.BranchPolicy.STALL)
                .withMemoryModel(ExecuteLatencies.unit(), null, new CacheConfig(64, 16, 1, 10));
        PipelineSchedule without = PipelineSchedule.build(trace, l1Only);
        check(lost(without, StallCause.DCACHE_MISS) == 30 && without.secondLevelCacheStats() == null, "three L1 misses at 10 each, no L2");
        PipelineSchedule with = PipelineSchedule.build(trace, l1Only.withSecondLevelCache(new CacheConfig(256, 16, 2, 30)));
        // Two cold lines miss L1 and L2 (10 + 30 each); the conflict re-fetch of address 0 misses L1 but hits L2 (10).
        check(lost(with, StallCause.DCACHE_MISS) == 40 + 40 + 10, "40 + 40 + 10, got " + lost(with, StallCause.DCACHE_MISS));
        check(with.secondLevelCacheStats().accesses() == 3 && with.secondLevelCacheStats().misses == 2, "L2 sees only the L1 misses");
        check(with.dataCacheStats().misses == 3, "L1 behaviour is unchanged by adding an L2");
    }

    // ---------------------------------------------------------------- properties
    static void overlappedIsBetweenIdealAndBlockingOnEverySample() throws Exception {
        for (PipelineSamples.Sample sample : PipelineSamples.all()) {
            DynamicTraceRecorder.TraceResult trace = new DynamicTraceRecorder(100000).record(PipelineSamples.assemble(sample));
            for (PipelineConfig base : new PipelineConfig[] { ExtendedTimingTest.cfg(PipelineConfig.BranchPolicy.STALL),
                    ExtendedTimingTest.cfg(PipelineConfig.BranchPolicy.TWO_BIT),
                    new PipelineConfig(PipelineConfig.ForwardingMode.EX_MEM_ONLY, false, PipelineConfig.BranchResolutionStage.ID,
                            PipelineConfig.BranchPolicy.PREDICT_NOT_TAKEN, false, 16) }) {
                int ideal = PipelineSchedule.build(trace, base).totalCycles();
                int blocking = PipelineSchedule.build(trace, base.withMemoryModel(ExecuteLatencies.textbook(), null, null)).totalCycles();
                int overlap = PipelineSchedule.build(trace, base.withMemoryModel(ExecuteLatencies.textbookOverlapped(), null, null)).totalCycles();
                check(ideal <= overlap && overlap <= blocking, sample.name + ": ideal " + ideal + " <= overlapped " + overlap + " <= blocking " + blocking);
            }
        }
    }

    /** Statistics, explanations and source attribution describe the same lost cycles with every feature on. */
    static void everythingStaysConsistentAcrossLayers() throws Exception {
        PipelineConfig all = new PipelineConfig(PipelineConfig.ForwardingMode.FULL, true, PipelineConfig.BranchResolutionStage.EX,
                PipelineConfig.BranchPolicy.TWO_BIT, false, 16, ExecuteLatencies.textbookOverlapped().withSyscall(5),
                new CacheConfig(64, 16, 1, 10), new CacheConfig(256, 16, 2, 10, true), true,
                new CacheConfig(1024, 16, 4, 30));
        List<DynamicTraceRecorder.TraceResult> traces = new ArrayList<DynamicTraceRecorder.TraceResult>();
        for (PipelineSamples.Sample sample : PipelineSamples.all())
            traces.add(new DynamicTraceRecorder(100000).record(PipelineSamples.assemble(sample)));
        traces.add(ExtendedTimingTest.record(".text\nmain: li $t0,0x7fffffff\n add $t1,$t0,$t0\n lw $t2,1($zero)\n mult $t0,$t0\n mflo $t3\n li $v0,10\n syscall\n" + HANDLER, null));
        for (PipelineConfig cfg : new PipelineConfig[] { all, all.withMemoryModel(ExecuteLatencies.textbook(), null, null).withUnifiedMemory(true) }) {
            for (DynamicTraceRecorder.TraceResult trace : traces) {
                PipelineSchedule schedule = PipelineSchedule.build(trace, cfg);          // asserts exact accounting
                int totalLost = schedule.totalCycles() - (trace.entries.size() + 4);
                Map<StallCause, Integer> fromExplanations = new EnumMap<StallCause, Integer>(StallCause.class);
                for (StallCause c : StallCause.values()) fromExplanations.put(c, 0);
                int explained = 0;
                for (HazardExplanation e : HazardExplainer.explain(trace, schedule, cfg)) {
                    fromExplanations.put(e.hazardType, fromExplanations.get(e.hazardType) + e.stallCycles);
                    explained += e.stallCycles;
                    check(e.summary != null && !e.summary.isEmpty(), "explanation text for " + e.hazardType);
                }
                for (StallCause c : StallCause.values())
                    check(fromExplanations.get(c) == lost(schedule, c), "explanations disagree with statistics for " + c);
                check(explained == totalLost, "explanations account for " + explained + " of " + totalLost);
                int attributed = 0;
                for (PipelineAttribution.LineAttribution line : PipelineAttribution.build(trace, schedule, cfg, false).lines) attributed += line.cyclesLost;
                check(attributed == totalLost, "source attribution accounts for " + attributed + " of " + totalLost);
            }
        }
    }

    static int lost(PipelineSchedule s, StallCause c) { return ExtendedTimingTest.lost(s, c); }
    static void check(boolean c, String m) { ExtendedTimingTest.check(c, m); }
}
