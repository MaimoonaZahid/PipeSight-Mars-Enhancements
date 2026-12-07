package test.pipeline;

import java.io.File;
import java.io.FileWriter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import mars.Globals;
import mars.MIPSprogram;
import mars.ProgramStatement;
import mars.simulator.pipeline.DynamicTraceRecorder;
import mars.simulator.pipeline.InstructionInfo;
import mars.simulator.pipeline.PipelineSamples;
import mars.simulator.pipeline.ResearchPipelinePane;
import mars.simulator.pipeline.model.CacheConfig;
import mars.simulator.pipeline.model.CacheModel;
import mars.simulator.pipeline.model.ExecuteLatencies;
import mars.simulator.pipeline.model.HazardExplainer;
import mars.simulator.pipeline.model.HazardExplanation;
import mars.simulator.pipeline.model.PipelineAttribution;
import mars.simulator.pipeline.model.PipelineConfig;
import mars.simulator.pipeline.model.PipelineDesignSpace;
import mars.simulator.pipeline.model.PipelineSchedule;
import mars.simulator.pipeline.model.PipelineStage;
import mars.simulator.pipeline.model.StallCause;

/**
 * Tests for the accuracy fixes (exact branch outcomes, per-flag FP condition codes, precise syscall register
 * use, scripted input) and for the optional extended timing (multi-cycle execute, instruction and data caches).
 * Every case assembles real MARS source and runs it through the real simulator.
 */
public class ExtendedTimingTest {
    private static final CacheConfig TINY_DIRECT = new CacheConfig(64, 16, 1, 10);
    private static final CacheConfig TWO_WAY = new CacheConfig(256, 16, 2, 10);

    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        Globals.initialize(false);
        Globals.getSettings().setDelayedBranchingEnabledNonPersistent(false);

        branchToNextInstructionIsEvaluatedExactly();
        fpFlagsAreTrackedIndividually();
        syscallRegistersAreServiceSpecific();
        scriptedInputDrivesReadSyscalls();
        cacheModelHitsMissesAndLru();
        defaultsAreUnchanged();
        multiCycleMultiplyFreezesPipeline();
        dataCacheMissesFreezePipeline();
        instructionCacheMissesDelayFetch();
        derivedConfigsKeepTimingOptions();
        freezeInvariantHoldsOnEverySample();
        crossLayerConsistencyWithExtendedTiming();
        extendedScheduleRenders();
        System.out.println("ExtendedTimingTest: PASS");
    }

    // ------------------------------------------------------------- accuracy fixes
    static void branchToNextInstructionIsEvaluatedExactly() throws Exception {
        // bne never branches, yet its target is the very next instruction: inferring the outcome from the
        // next PC would call it taken. beq always branches to the next instruction.
        String asm = ".text\nmain: li $t0,1\n bne $t0,$t0,L1\nL1: beq $t0,$t0,L2\nL2: li $v0,10\n syscall\n";
        DynamicTraceRecorder.TraceResult trace = record(asm, null);
        check(trace.completed, "program should complete");
        check(Boolean.FALSE.equals(trace.entries.get(1).isTaken()), "bne with equal operands is NOT taken, got " + trace.entries.get(1).isTaken());
        check(Boolean.TRUE.equals(trace.entries.get(2).isTaken()), "beq with equal operands is taken, got " + trace.entries.get(2).isTaken());

        // A taken branch to the next instruction fetches the right instruction, so predict-not-taken pays nothing...
        PipelineConfig notTaken = cfg(PipelineConfig.BranchPolicy.PREDICT_NOT_TAKEN);
        check(lost(PipelineSchedule.build(trace, notTaken), StallCause.CONTROL_FLUSH) == 0,
                "predict-not-taken must not charge a flush when the target is the next instruction");
        // ...while the STALL policy charges every branch regardless.
        check(lost(PipelineSchedule.build(trace, cfg(PipelineConfig.BranchPolicy.STALL)), StallCause.CONTROL_FLUSH) == 4,
                "STALL charges 2 cycles for each of the two branches");

        // Branch outcomes on other conditions, checked against what really happened.
        String conditions = ".text\nmain: li $t0,-1\n li $t1,0\n li $t2,5\n"
                + " bltz $t0,A\n nop\nA: bgez $t0,B\n nop\nB: bgtz $t2,C\n nop\nC: blez $t2,D\n nop\nD: beq $t1,$zero,E\n nop\nE: li $v0,10\n syscall\n";
        DynamicTraceRecorder.TraceResult c = record(conditions, null);
        List<Boolean> expected = java.util.Arrays.asList(true, false, true, false, true);
        int seen = 0;
        for (DynamicTraceRecorder.TraceEntry e : c.entries) {
            String n = e.statement.getInstruction().getName();
            if (n.equals("bltz") || n.equals("bgez") || n.equals("bgtz") || n.equals("blez") || n.equals("beq")) {
                check(e.isTaken().booleanValue() == expected.get(seen).booleanValue(), n + " outcome wrong: " + e.isTaken());
                seen++;
            }
        }
        check(seen == 5, "all five branches should be traced");
    }

    static void fpFlagsAreTrackedIndividually() throws Exception {
        // c.eq.s with no flag writes flag 0; with "2," it writes flag 2 only.
        InstructionInfo cmp0 = info(".text\nmain: c.eq.s $f0,$f1\n", 0);
        InstructionInfo cmp2 = info(".text\nmain: c.eq.s 2,$f0,$f1\n", 0);
        check(cmp0.writes.contains(InstructionInfo.fcc(0)) && !cmp0.writes.contains(InstructionInfo.fcc(2)), "short c.eq.s writes flag 0 only");
        check(cmp2.writes.contains(InstructionInfo.fcc(2)) && !cmp2.writes.contains(InstructionInfo.fcc(0)), "c.eq.s 2,... writes flag 2 only");
        InstructionInfo b2 = info(".text\nmain: bc1t 2,L\nL: nop\n", 0);
        InstructionInfo b0 = info(".text\nmain: bc1f L\nL: nop\n", 0);
        check(b2.reads.contains(InstructionInfo.fcc(2)) && !b2.reads.contains(InstructionInfo.fcc(0)), "bc1t 2 reads flag 2 only");
        check(b0.reads.contains(InstructionInfo.fcc(0)), "bc1f reads flag 0");
        InstructionInfo mv = info(".text\nmain: movf $t1,$t2,3\n", 0);
        check(mv.reads.contains(InstructionInfo.fcc(3)) && !mv.reads.contains(InstructionInfo.fcc(0)), "movf ...,3 reads flag 3");

        // Different flags must not create a dependence: compare into flag 1, branch on flag 0 straight after.
        // Branches resolve in ID here, so a real dependence would cost a BRANCH_OPERAND stall.
        String asm = ".text\nmain: c.eq.s 1,$f0,$f1\n bc1t L\n nop\nL: li $v0,10\n syscall\n";
        PipelineConfig idStage = new PipelineConfig(PipelineConfig.ForwardingMode.FULL, true,
                PipelineConfig.BranchResolutionStage.ID, PipelineConfig.BranchPolicy.STALL, false, 64);
        check(lost(PipelineSchedule.build(record(asm, null), idStage), StallCause.BRANCH_OPERAND) == 0,
                "a compare into flag 1 must not stall a branch on flag 0");
        String same = ".text\nmain: c.eq.s 1,$f0,$f1\n bc1t 1,L\n nop\nL: li $v0,10\n syscall\n";
        check(lost(PipelineSchedule.build(record(same, null), idStage), StallCause.BRANCH_OPERAND) > 0,
                "a compare into flag 1 must stall a branch on flag 1");

        // The branch outcome itself must use the named flag.
        DynamicTraceRecorder.TraceResult t = record(".text\nmain: c.eq.s 2,$f0,$f1\n bc1t 2,A\n nop\nA: bc1t 3,B\n nop\nB: li $v0,10\n syscall\n", null);
        int idx = 0;
        for (DynamicTraceRecorder.TraceEntry e : t.entries) {
            if (e.statement.getInstruction().getName().equals("bc1t")) {
                boolean expectTaken = idx == 0;   // flag 2 was set (0.0 == 0.0); flag 3 never was
                check(e.isTaken().booleanValue() == expectTaken, "bc1t #" + idx + " outcome " + e.isTaken());
                idx++;
            }
        }
        check(idx == 2, "both bc1t should execute");
    }

    static void syscallRegistersAreServiceSpecific() throws Exception {
        // Static analysis stays conservative; the dynamic entry knows the service.
        MIPSprogram p = assemble(".text\nmain: li $v0,1\n li $a0,5\n syscall\n li $v0,10\n syscall\n");
        InstructionInfo conservative = InstructionInfo.analyze((ProgramStatement) p.getMachineList().get(2));
        check(conservative.reads.contains(7) && conservative.writes.contains(2), "static syscall analysis is conservative");

        DynamicTraceRecorder.TraceResult trace = new DynamicTraceRecorder(1000).record(p);
        DynamicTraceRecorder.TraceEntry printInt = trace.entries.get(2);
        check(printInt.syscallService() != null && printInt.syscallService().intValue() == 1, "service number captured at fetch");
        InstructionInfo exact = InstructionInfo.analyze(printInt);
        check(exact.isSyscall && exact.reads.contains(2) && exact.reads.contains(4), "print_int reads $v0 and $a0");
        check(!exact.reads.contains(5) && !exact.reads.contains(7), "print_int does not read $a1/$a3");
        check(exact.writes.isEmpty(), "print_int writes nothing");
        InstructionInfo exit = InstructionInfo.analyze(trace.entries.get(4));
        check(exit.reads.contains(2) && exit.reads.size() == 1 && exit.writes.isEmpty(), "exit reads only $v0");

        // Services whose result is not in $v0.
        DynamicTraceRecorder.TraceEntry rand = DynamicTraceRecorder.TraceEntry.synthetic(1, 0, (ProgramStatement) p.getMachineList().get(2), false, null, null).withSyscallService(42);
        InstructionInfo r = InstructionInfo.analyze(rand);
        check(r.writes.contains(4) && !r.writes.contains(2), "rand-int-range returns in $a0");
        DynamicTraceRecorder.TraceEntry readD = DynamicTraceRecorder.TraceEntry.synthetic(1, 0, (ProgramStatement) p.getMachineList().get(2), false, null, null).withSyscallService(7);
        check(InstructionInfo.analyze(readD).writes.contains(InstructionInfo.FPR_BASE) && InstructionInfo.analyze(readD).writes.contains(InstructionInfo.FPR_BASE + 1), "read_double returns in $f0/$f1");
        DynamicTraceRecorder.TraceEntry unknown = DynamicTraceRecorder.TraceEntry.synthetic(1, 0, (ProgramStatement) p.getMachineList().get(2), false, null, null).withSyscallService(999);
        check(InstructionInfo.analyze(unknown).reads.contains(7), "an unknown service falls back to the conservative model");

        // The false stall it removes: lw $a1 directly before print_int (which never reads $a1).
        String falseStall = ".data\nx: .word 3\n.text\nmain: la $t0,x\n li $v0,1\n li $a0,5\n lw $a1,0($t0)\n syscall\n li $v0,10\n syscall\n";
        check(lost(PipelineSchedule.build(record(falseStall, null), cfg(PipelineConfig.BranchPolicy.STALL)), StallCause.LOAD_USE) == 0,
                "print_int must not wait for a load into $a1");
        // ...while a real dependence is kept: lw $a0 directly before print_int.
        String realStall = ".data\nx: .word 3\n.text\nmain: la $t0,x\n li $v0,1\n lw $a0,0($t0)\n syscall\n li $v0,10\n syscall\n";
        check(lost(PipelineSchedule.build(record(realStall, null), cfg(PipelineConfig.BranchPolicy.STALL)), StallCause.LOAD_USE) == 1,
                "print_int must still wait for a load into $a0");
    }

    static void scriptedInputDrivesReadSyscalls() throws Exception {
        String asm = ".text\nmain: li $v0,5\n syscall\n move $t0,$v0\n li $v0,5\n syscall\n addu $a0,$t0,$v0\n li $v0,1\n syscall\n li $v0,10\n syscall\n";
        DynamicTraceRecorder.TraceResult ok = record(asm, "40\n2\n");
        check(ok.completed && ok.exception == null, "program with scripted input completes: " + ok.incompleteReason());
        InstructionInfo readInt = InstructionInfo.analyze(ok.entries.get(1));
        check(readInt.writes.contains(2) && !readInt.reads.contains(4), "read_int writes $v0 and reads no argument");
        // Same program, no input left: must fail like MARS does on an empty line, not hang or crash with an NPE.
        DynamicTraceRecorder.TraceResult starved = record(asm, "7\n");
        check(starved.exception != null && !starved.completed, "exhausted input is reported as a program error");
        check(starved.incompleteReason().contains("error"), "reason is student-readable: " + starved.incompleteReason());
        // Scripted input is switched off again afterwards.
        mars.util.SystemIO.setScriptedInput(null);
    }

    // ------------------------------------------------------------- cache model
    static void cacheModelHitsMissesAndLru() {
        CacheModel direct = new CacheModel(TINY_DIRECT);          // 4 sets of one 16-byte line
        check(!direct.access(0) && direct.access(4) && direct.access(8) && direct.access(12), "one line serves four words");
        check(!direct.access(16), "next line is a cold miss");
        check(!direct.access(64) && !direct.access(0), "addresses 64 apart conflict in a 64-byte direct-mapped cache");
        check(direct.hits() == 3 && direct.misses() == 4, "hit/miss counters: " + direct.hits() + "/" + direct.misses());

        CacheModel twoWay = new CacheModel(TWO_WAY);              // 8 sets, 2 ways; stride 128 shares a set
        check(!twoWay.access(0) && !twoWay.access(128), "two cold misses fill both ways");
        check(twoWay.access(0) && twoWay.access(128), "both stay resident");
        twoWay.access(0);                                         // 0 is now most recently used
        check(!twoWay.access(256), "third line in the set evicts the least recently used (128)");
        check(twoWay.access(0), "line 0 survived");
        check(!twoWay.access(128), "line 128 was the victim");
        try { new CacheConfig(100, 16, 1, 10); throw new AssertionError("non power-of-two size accepted"); }
        catch (IllegalArgumentException expected) { }
    }

    // ------------------------------------------------------------- timing features
    static void defaultsAreUnchanged() {
        PipelineConfig d = PipelineConfig.defaults();
        check(!d.hasExtendedTiming() && d.latencies.isUnit() && d.instructionCache == null && d.dataCache == null,
                "default configuration has no extended timing");
        check(!new ResearchPipelinePane().getConfig().hasExtendedTiming(), "the UI defaults to the classic pipeline");
    }

    static void multiCycleMultiplyFreezesPipeline() throws Exception {
        String asm = ".text\nmain: li $t0,3\n li $t1,4\n mult $t0,$t1\n mflo $t2\n div $t0,$t1\n mflo $t3\n li $v0,10\n syscall\n";
        DynamicTraceRecorder.TraceResult trace = record(asm, null);
        PipelineConfig base = cfg(PipelineConfig.BranchPolicy.STALL);
        PipelineConfig slow = base.withMemoryModel(ExecuteLatencies.textbook(), null, null);   // mul 4, div 10
        PipelineSchedule fast = PipelineSchedule.build(trace, base);
        PipelineSchedule held = PipelineSchedule.build(trace, slow);
        check(held.totalCycles() == fast.totalCycles() + 3 + 9, "mult adds 3 and div adds 9 cycles: " + fast.totalCycles() + " -> " + held.totalCycles());
        check(lost(held, StallCause.MULTI_CYCLE) == 12, "12 cycles attributed to MULTI_CYCLE");
        for (StallCause cause : StallCause.values()) if (cause != StallCause.MULTI_CYCLE)
            check(lost(held, cause) == lost(fast, cause), "other causes are untouched: " + cause);
        check(count(held, StallCause.MULTI_CYCLE) == 12, "each held cycle is drawn exactly once");
        // The held cycles belong to the mult and div, shown in EX.
        for (int c = 0; c < held.totalCycles(); c++) {
            PipelineSchedule.Cell cell = held.cell(c, PipelineStage.EX);
            if (cell.cause == StallCause.MULTI_CYCLE) {
                String name = trace.entries.get(cell.instructionIndex).statement.getInstruction().getName();
                check(name.equals("mult") || name.equals("div"), "held cell belongs to " + name);
            }
        }
    }

    static void dataCacheMissesFreezePipeline() throws Exception {
        // Eight consecutive words span two 16-byte lines: two cold misses, six hits.
        String asm = ".data\narr: .word 1,2,3,4,5,6,7,8\n.text\nmain: la $t0,arr\n lw $t1,0($t0)\n lw $t2,4($t0)\n lw $t3,8($t0)\n lw $t4,12($t0)\n"
                + " lw $t5,16($t0)\n lw $t6,20($t0)\n lw $t7,24($t0)\n lw $t8,28($t0)\n li $v0,10\n syscall\n";
        DynamicTraceRecorder.TraceResult trace = record(asm, null);
        PipelineConfig base = cfg(PipelineConfig.BranchPolicy.STALL);
        PipelineSchedule fast = PipelineSchedule.build(trace, base);
        PipelineSchedule cached = PipelineSchedule.build(trace, base.withMemoryModel(ExecuteLatencies.unit(), null, TINY_DIRECT));
        check(cached.dataCacheStats().misses == 2 && cached.dataCacheStats().hits == 6,
                "two lines: " + cached.dataCacheStats().misses + " misses, " + cached.dataCacheStats().hits + " hits");
        check(cached.instructionCacheStats() == null, "no instruction cache configured");
        check(lost(cached, StallCause.DCACHE_MISS) == 20 && cached.totalCycles() == fast.totalCycles() + 20,
                "two 10-cycle misses freeze the pipeline for 20 cycles");
        check(count(cached, StallCause.DCACHE_MISS) == 20, "each held cycle drawn once");
        // Reusing the lines a second time is all hits.
        String twice = asm.replace(" li $v0,10", " lw $s0,0($t0)\n lw $s1,16($t0)\n li $v0,10");
        PipelineSchedule second = PipelineSchedule.build(record(twice, null), base.withMemoryModel(ExecuteLatencies.unit(), null, TINY_DIRECT));
        check(second.dataCacheStats().misses == 2, "re-touching resident lines does not miss again");
    }

    static void instructionCacheMissesDelayFetch() throws Exception {
        StringBuilder sb = new StringBuilder(".text\nmain: ");
        for (int i = 0; i < 11; i++) sb.append("addiu $t0,$t0,1\n ");
        sb.append("li $v0,10\n syscall\n");
        DynamicTraceRecorder.TraceResult trace = record(sb.toString(), null);
        check(trace.entries.size() == 13, "13 straight-line instructions");
        PipelineConfig base = cfg(PipelineConfig.BranchPolicy.STALL);
        PipelineSchedule fast = PipelineSchedule.build(trace, base);
        PipelineSchedule cached = PipelineSchedule.build(trace, base.withMemoryModel(ExecuteLatencies.unit(), TINY_DIRECT, null));
        check(cached.instructionCacheStats().misses == 4 && cached.instructionCacheStats().hits == 9,
                "13 instructions over 4 lines: " + cached.instructionCacheStats().misses + " misses");
        check(lost(cached, StallCause.ICACHE_MISS) == 40 && cached.totalCycles() == fast.totalCycles() + 40,
                "four cold lines cost 4 x 10 cycles of front-end stall");
        check(lost(cached, StallCause.CONTROL_FLUSH) == lost(fast, StallCause.CONTROL_FLUSH), "fetch misses are not blamed on control flow");

        // A small loop fits the cache: only cold misses however many iterations run.
        String loop = ".text\nmain: li $t0,50\nL: addiu $t0,$t0,-1\n bne $t0,$zero,L\n li $v0,10\n syscall\n";
        PipelineSchedule looped = PipelineSchedule.build(record(loop, null), base.withMemoryModel(ExecuteLatencies.unit(), TINY_DIRECT, null));
        check(looped.instructionCacheStats().misses == 2 && looped.instructionCacheStats().hits > 90, "loop stays resident");
    }

    static void derivedConfigsKeepTimingOptions() throws Exception {
        DynamicTraceRecorder.TraceResult trace = record(".text\nmain: li $t0,3\n mult $t0,$t0\n mflo $t1\n li $v0,10\n syscall\n", null);
        PipelineConfig base = cfg(PipelineConfig.BranchPolicy.STALL).withMemoryModel(ExecuteLatencies.textbook(), TINY_DIRECT, TWO_WAY);
        for (PipelineDesignSpace.Entry entry : PipelineDesignSpace.compare(trace, base).entries) {
            check(entry.config.latencies.equals(base.latencies) && TINY_DIRECT.equals(entry.config.instructionCache)
                    && TWO_WAY.equals(entry.config.dataCache), "design-space entry dropped a timing option: " + entry.label());
            check(entry.schedule.statistics().cyclesLostByCause.get(StallCause.MULTI_CYCLE) == 3, "mult latency applies in " + entry.label());
        }
    }

    // ------------------------------------------------------------- properties over every sample
    /**
     * Multi-cycle execute and data-cache misses are a uniform freeze, so relative timing is unchanged: the
     * extended schedule must cost exactly the classic schedule plus the independently computed extra cycles,
     * with every other cause identical.
     */
    static void freezeInvariantHoldsOnEverySample() throws Exception {
        ExecuteLatencies slow = new ExecuteLatencies(5, 11, 3, 6, 13, 9);
        int checked = 0;
        for (PipelineSamples.Sample sample : PipelineSamples.all()) {
            DynamicTraceRecorder.TraceResult trace = new DynamicTraceRecorder(100000).record(PipelineSamples.assemble(sample));
            for (PipelineConfig base : new PipelineConfig[] { cfg(PipelineConfig.BranchPolicy.STALL), cfg(PipelineConfig.BranchPolicy.TWO_BIT),
                    new PipelineConfig(PipelineConfig.ForwardingMode.NONE, false, PipelineConfig.BranchResolutionStage.MEM,
                            PipelineConfig.BranchPolicy.PREDICT_NOT_TAKEN, false, 8) }) {
                PipelineConfig ext = base.withMemoryModel(slow, null, TWO_WAY);
                PipelineSchedule a = PipelineSchedule.build(trace, base);
                PipelineSchedule b = PipelineSchedule.build(trace, ext);       // builder asserts exact accounting
                int expectedExtra = 0;
                CacheModel model = new CacheModel(TWO_WAY);
                for (DynamicTraceRecorder.TraceEntry e : trace.entries) {
                    InstructionInfo info = InstructionInfo.analyze(e);
                    expectedExtra += slow.cyclesFor(info.mnemonic) - 1;
                    if ((info.isLoad || info.isStore) && e.effectiveMemoryAddress() != null
                            && !model.access(e.effectiveMemoryAddress().intValue())) expectedExtra += TWO_WAY.missPenalty;
                }
                check(b.totalCycles() == a.totalCycles() + expectedExtra, sample.name + ": " + a.totalCycles() + " + " + expectedExtra + " != " + b.totalCycles());
                for (StallCause cause : new StallCause[] { StallCause.LOAD_USE, StallCause.RAW_NO_FORWARD, StallCause.BRANCH_OPERAND, StallCause.CONTROL_FLUSH })
                    check(lost(a, cause) == lost(b, cause), sample.name + ": hazard decisions changed for " + cause);
                check(lost(b, StallCause.MULTI_CYCLE) + lost(b, StallCause.DCACHE_MISS) == expectedExtra, sample.name + ": attribution of freezes");
                check(lost(b, StallCause.ICACHE_MISS) == 0, "no instruction cache configured");
                checked++;
            }
        }
        check(checked > 0, "samples were checked");
    }

    /** Statistics, per-instruction explanations, and source attribution must describe the same lost cycles. */
    static void crossLayerConsistencyWithExtendedTiming() throws Exception {
        PipelineConfig ext = cfg(PipelineConfig.BranchPolicy.TWO_BIT).withMemoryModel(ExecuteLatencies.textbook(), TINY_DIRECT, TWO_WAY);
        for (PipelineSamples.Sample sample : PipelineSamples.all()) {
            DynamicTraceRecorder.TraceResult trace = new DynamicTraceRecorder(100000).record(PipelineSamples.assemble(sample));
            PipelineSchedule schedule = PipelineSchedule.build(trace, ext);
            int totalLost = schedule.totalCycles() - (trace.entries.size() + 4);
            Map<StallCause, Integer> fromExplanations = new EnumMap<StallCause, Integer>(StallCause.class);
            for (StallCause c : StallCause.values()) fromExplanations.put(c, 0);
            int explained = 0;
            for (HazardExplanation e : HazardExplainer.explain(trace, schedule, ext)) {
                fromExplanations.put(e.hazardType, fromExplanations.get(e.hazardType) + e.stallCycles);
                explained += e.stallCycles;
                check(e.summary != null && !e.summary.isEmpty(), sample.name + ": explanation text for " + e.hazardType);
            }
            for (StallCause c : StallCause.values())
                check(fromExplanations.get(c) == lost(schedule, c), sample.name + ": explanations disagree with statistics for " + c);
            check(explained == totalLost, sample.name + ": explanations account for " + explained + " of " + totalLost);
            int attributed = 0;
            for (PipelineAttribution.LineAttribution line : PipelineAttribution.build(trace, schedule, ext, false).lines) attributed += line.cyclesLost;
            check(attributed == totalLost, sample.name + ": source attribution accounts for " + attributed + " of " + totalLost);
        }
    }

    static void extendedScheduleRenders() throws Exception {
        PipelineConfig ext = cfg(PipelineConfig.BranchPolicy.STALL).withMemoryModel(ExecuteLatencies.textbook(), TINY_DIRECT, TINY_DIRECT);
        PipelineSamples.Sample sample = PipelineSamples.all().get(0);
        DynamicTraceRecorder.TraceResult trace = new DynamicTraceRecorder(100000).record(PipelineSamples.assemble(sample));
        for (boolean dark : new boolean[] { false, true }) {
            ResearchPipelinePane pane = new ResearchPipelinePane();
            if (dark) PipelineRenderSmokeTest.toggle(pane, "Dark theme");
            pane.setSize(1300, 850);
            pane.load(trace, PipelineSchedule.build(trace, ext));
            for (javax.swing.JTabbedPane tabs : PipelineRenderSmokeTest.tabbedPanes(pane))
                for (int i = 0; i < tabs.getTabCount(); i++) {
                    tabs.setSelectedIndex(i);
                    PipelineRenderSmokeTest.render(pane, "extended dark=" + dark + " tab=" + i);
                }
        }
    }

    // ------------------------------------------------------------- helpers
    static PipelineConfig cfg(PipelineConfig.BranchPolicy policy) {
        return new PipelineConfig(PipelineConfig.ForwardingMode.FULL, true, PipelineConfig.BranchResolutionStage.EX, policy, false, 64);
    }

    static int lost(PipelineSchedule s, StallCause c) { return s.statistics().cyclesLostByCause.get(c).intValue(); }

    static int count(PipelineSchedule s, StallCause cause) {
        int n = 0;
        for (int c = 0; c < s.totalCycles(); c++) for (PipelineStage st : PipelineStage.values())
            if (st != PipelineStage.BUBBLE && s.cell(c, st).cause == cause) n++;
        return n;
    }

    static InstructionInfo info(String asm, int index) throws Exception {
        return InstructionInfo.analyze((ProgramStatement) assemble(asm).getMachineList().get(index));
    }

    static DynamicTraceRecorder.TraceResult record(String asm, String input) throws Exception {
        return new DynamicTraceRecorder(100000).record(assemble(asm), input);
    }

    static MIPSprogram assemble(String asm) throws Exception {
        File f = File.createTempFile("ext", ".asm");
        f.deleteOnExit();
        FileWriter w = new FileWriter(f); w.write(asm); w.close();
        MIPSprogram p = new MIPSprogram();
        p.readSource(f.getPath());
        p.tokenize();
        ArrayList<MIPSprogram> l = new ArrayList<MIPSprogram>();
        l.add(p);
        p.assemble(l, true);
        return p;
    }

    static void check(boolean c, String m) { if (!c) throw new AssertionError(m); }
}
