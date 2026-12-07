package test.pipeline;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import mars.Globals;
import mars.simulator.pipeline.DynamicTraceRecorder;
import mars.simulator.pipeline.PipelineSamples;
import mars.simulator.pipeline.model.CacheConfig;
import mars.simulator.pipeline.model.CacheModel;
import mars.simulator.pipeline.model.ExecuteLatencies;
import mars.simulator.pipeline.model.HazardExplainer;
import mars.simulator.pipeline.model.HazardExplanation;
import mars.simulator.pipeline.model.PipelineAttribution;
import mars.simulator.pipeline.model.PipelineConfig;
import mars.simulator.pipeline.model.PipelineSchedule;
import mars.simulator.pipeline.model.StallCause;

/**
 * Tests for double-word accesses, syscall traps, the TLB, write-back and prefetching caches, early-out
 * multiply/divide, configurable functional units and wrong-path I-cache fetches. Expected numbers are derived by
 * hand from the model's rules.
 */
public class ModelOptionsTest {
    private static final String HANDLER = ".ktext 0x80000180\n mfc0 $k0,$14\n addiu $k0,$k0,4\n mtc0 $k0,$14\n eret\n";

    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        Globals.initialize(false);
        Globals.getSettings().setDelayedBranchingEnabledNonPersistent(false);

        doubleWordAccessesTouchTwoWords();
        syscallCanBeATrap();
        tlbMissesAreTranslatedSeparately();
        writeBackChargesDirtyEvictions();
        prefetchTurnsSequentialMissesIntoHits();
        earlyOutLatencyDependsOnOperands();
        functionalUnitsAreConfigurable();
        wrongPathFetchesPolluteAndPrefetchTheICache();
        cacheModelExtras();
        everythingStaysConsistent();
        allOptionsRender();
        System.out.println("ModelOptionsTest: PASS");
    }

    static PipelineConfig base() { return ExtendedTimingTest.cfg(PipelineConfig.BranchPolicy.STALL); }
    static int lost(PipelineSchedule s, StallCause c) { return ExtendedTimingTest.lost(s, c); }
    static void check(boolean c, String m) { ExtendedTimingTest.check(c, m); }
    static DynamicTraceRecorder.TraceResult record(String asm) throws Exception { return ExtendedTimingTest.record(asm, null); }

    // ------------------------------------------------------------------ double-word
    static void doubleWordAccessesTouchTwoWords() throws Exception {
        String asm = ".data\nd: .double 1.5\n.text\nmain: la $t0,d\n ldc1 $f2,0($t0)\n li $v0,10\n syscall\n";
        DynamicTraceRecorder.TraceResult trace = record(asm);
        // 4-byte lines: the two words of the double are two different lines, so two cold misses.
        PipelineSchedule narrow = PipelineSchedule.build(trace, base().withMemoryModel(ExecuteLatencies.unit(), null, new CacheConfig(64, 4, 1, 10)));
        check(narrow.dataCacheStats().accesses() == 2 && narrow.dataCacheStats().misses == 2, "ldc1 is two word accesses");
        check(lost(narrow, StallCause.DCACHE_MISS) == 20, "both words miss: 20 cycles, got " + lost(narrow, StallCause.DCACHE_MISS));
        // 16-byte lines: both words share one line: one miss and one hit.
        PipelineSchedule wide = PipelineSchedule.build(trace, base().withMemoryModel(ExecuteLatencies.unit(), null, new CacheConfig(64, 16, 1, 10)));
        check(wide.dataCacheStats().accesses() == 2 && wide.dataCacheStats().misses == 1, "same line: one miss, one hit");
        check(lost(wide, StallCause.DCACHE_MISS) == 10, "one fill");
        // A plain word load is still a single access.
        DynamicTraceRecorder.TraceResult word = record(".data\nw: .word 1\n.text\nmain: la $t0,w\n lw $t1,0($t0)\n li $v0,10\n syscall\n");
        check(PipelineSchedule.build(word, base().withMemoryModel(ExecuteLatencies.unit(), null, new CacheConfig(64, 4, 1, 10))).dataCacheStats().accesses() == 1,
                "lw is one access");
    }

    // ------------------------------------------------------------------ syscall trap
    static void syscallCanBeATrap() throws Exception {
        String asm = ".text\nmain: li $v0,1\n li $a0,7\n syscall\n li $v0,1\n li $a0,8\n syscall\n li $v0,10\n syscall\n";
        DynamicTraceRecorder.TraceResult trace = record(asm);
        PipelineSchedule plain = PipelineSchedule.build(trace, base());
        check(lost(plain, StallCause.EXCEPTION) == 0, "by default a syscall is just an instruction");
        PipelineConfig trap = base().withMemoryModel(ExecuteLatencies.unit().withSyscallTrap(true), null, null);
        PipelineSchedule s = PipelineSchedule.build(trace, trap);
        // Detected in EX (2 lost cycles each) for the two print syscalls; the final exit has nothing to flush.
        check(lost(s, StallCause.EXCEPTION) == 4, "two trapping syscalls x 2 cycles, got " + lost(s, StallCause.EXCEPTION));
        check(s.totalCycles() == plain.totalCycles() + 4, "no other cost");
        boolean text = false;
        for (HazardExplanation e : HazardExplainer.explain(trace, s, trap))
            if (e.hazardType == StallCause.EXCEPTION && e.summary.contains("traps into the operating system")) text = true;
        check(text, "the trap is explained as such");
        // Trap flush and syscall latency are independent costs and add up.
        PipelineSchedule both = PipelineSchedule.build(trace, base().withMemoryModel(ExecuteLatencies.unit().withSyscallTrap(true).withSyscall(10), null, null));
        check(lost(both, StallCause.EXCEPTION) == 4 && lost(both, StallCause.MULTI_CYCLE) == 27, "4 flush + 3 x 9 latency");
    }

    // ------------------------------------------------------------------ TLB
    static void tlbMissesAreTranslatedSeparately() throws Exception {
        String asm = ".data\nx: .word 5\n.text\nmain: la $t0,x\n lw $t1,0($t0)\n li $v0,10\n syscall\n";
        DynamicTraceRecorder.TraceResult trace = record(asm);
        // Two pages are used (text and data). With 2 entries each misses once; with 1 entry the text page is
        // evicted by the data access and has to be re-walked for the next fetch.
        PipelineSchedule two = PipelineSchedule.build(trace, base().withTlb(new CacheConfig(2 * 4096, 4096, 2, 20)));
        check(lost(two, StallCause.TLB_MISS) == 40, "text + data page walks, got " + lost(two, StallCause.TLB_MISS));
        check(two.tlbStats().misses == 2 && two.tlbStats().accesses() == 6, "5 fetches + 1 data access, 2 misses");
        PipelineSchedule one = PipelineSchedule.build(trace, base().withTlb(new CacheConfig(4096, 4096, 1, 20)));
        check(lost(one, StallCause.TLB_MISS) == 60 && one.tlbStats().misses == 3, "the lone entry is evicted: 3 walks, got " + lost(one, StallCause.TLB_MISS));
        check(one.totalCycles() == PipelineSchedule.build(trace, base()).totalCycles() + 60, "TLB cost is exactly the attributed cycles");
        // A TLB miss is never blamed on the caches.
        check(lost(one, StallCause.ICACHE_MISS) == 0 && lost(one, StallCause.DCACHE_MISS) == 0, "no cache configured");
        boolean fetchSide = false, dataSide = false;
        for (HazardExplanation e : HazardExplainer.explain(trace, one, base().withTlb(new CacheConfig(4096, 4096, 1, 20)))) {
            if (e.hazardType != StallCause.TLB_MISS) continue;
            if (e.summary.contains("fetch waited")) fetchSide = true;
            if (e.summary.contains("pipeline was held")) dataSide = true;
        }
        check(fetchSide && dataSide, "fetch-side and data-side TLB misses are explained differently");
    }

    // ------------------------------------------------------------------ write-back
    static void writeBackChargesDirtyEvictions() throws Exception {
        // 4 sets x 16 B direct: addresses 0 and 64 conflict. sw allocates a dirty line, lw 64 must evict it.
        String asm = ".data\narr: .space 128\n.text\nmain: la $t0,arr\n sw $t1,0($t0)\n lw $t2,64($t0)\n lw $t3,0($t0)\n li $v0,10\n syscall\n";
        DynamicTraceRecorder.TraceResult trace = record(asm);
        CacheConfig plain = new CacheConfig(64, 16, 1, 10);
        check(lost(PipelineSchedule.build(trace, base().withMemoryModel(ExecuteLatencies.unit(), null, plain)), StallCause.DCACHE_MISS) == 30,
                "three misses, write-back not modelled");
        PipelineSchedule wb = PipelineSchedule.build(trace, base().withMemoryModel(ExecuteLatencies.unit(), null, plain.withWriteBack(7)));
        // sw miss 10; lw 64 miss + dirty eviction 10+7; lw 0 miss evicting a clean line 10.
        check(lost(wb, StallCause.DCACHE_MISS) == 10 + 17 + 10, "37 with a write-back eviction, got " + lost(wb, StallCause.DCACHE_MISS));
        check(wb.dataCacheStats().writebacks == 1, "one dirty line written back");
        // A write buffer hides the store's own miss but not the load that has to wait for the eviction.
        PipelineSchedule buffered = PipelineSchedule.build(trace, base().withMemoryModel(ExecuteLatencies.unit(), null, plain.withWriteBack(7).withWriteBuffer(true)));
        check(lost(buffered, StallCause.DCACHE_MISS) == 17 + 10, "27 with a write buffer, got " + lost(buffered, StallCause.DCACHE_MISS));
    }

    // ------------------------------------------------------------------ prefetch
    static void prefetchTurnsSequentialMissesIntoHits() throws Exception {
        StringBuilder sb = new StringBuilder(".text\nmain: ");
        for (int i = 0; i < 11; i++) sb.append("addiu $t0,$t0,1\n ");
        sb.append("li $v0,10\n syscall\n");
        DynamicTraceRecorder.TraceResult trace = record(sb.toString());      // 13 instructions over 4 lines
        CacheConfig icache = new CacheConfig(64, 16, 1, 10);
        check(lost(PipelineSchedule.build(trace, base().withMemoryModel(ExecuteLatencies.unit(), icache, null)), StallCause.ICACHE_MISS) == 40, "4 cold lines");
        PipelineSchedule pf = PipelineSchedule.build(trace, base().withMemoryModel(ExecuteLatencies.unit(), icache.withPrefetch(true), null));
        // line 0 misses (and brings line 1), line 2 misses (and brings line 3).
        check(pf.instructionCacheStats().misses == 2 && pf.instructionCacheStats().prefetches == 2, "2 misses, 2 prefetched lines");
        check(lost(pf, StallCause.ICACHE_MISS) == 20, "prefetching halves the fetch stalls, got " + lost(pf, StallCause.ICACHE_MISS));
    }

    // ------------------------------------------------------------------ early-out
    static void earlyOutLatencyDependsOnOperands() throws Exception {
        ExecuteLatencies fixed = ExecuteLatencies.textbook();                 // mul 4, div 10
        ExecuteLatencies early = fixed.withEarlyOut(true);
        check(fixed.cyclesFor("div", 100, 7) == 10 && early.cyclesFor("div", 100, 7) == 7, "unit-level: 100/7 takes 2 + 5 quotient bits");
        check(early.cyclesFor("div", 100, 0) == 2, "divide by zero finishes at once");
        check(early.cyclesFor("div", 1 << 30, 3) == 10, "a long division is capped at the worst case");
        check(early.cyclesFor("mult", 1000, 5) == 2 && early.cyclesFor("mult", 3, 0x12345678) == 4, "multiplier size decides, capped at 4");
        check(early.cyclesFor("divu", -1, 3) > early.cyclesFor("div", -1, 3), "unsigned treats -1 as 0xFFFFFFFF");

        // End to end: the recorder captures the operand values at fetch.
        DynamicTraceRecorder.TraceResult smallDiv = record(".text\nmain: li $t0,100\n li $t1,7\n div $t0,$t1\n mflo $t2\n li $v0,10\n syscall\n");
        check(smallDiv.entries.get(2).operandA() != null && smallDiv.entries.get(2).operandA().intValue() == 100
                && smallDiv.entries.get(2).operandB().intValue() == 7, "operands captured at fetch");
        PipelineConfig blocking = base().withMemoryModel(fixed, null, null);
        PipelineConfig earlyOut = base().withMemoryModel(early, null, null);
        check(lost(PipelineSchedule.build(smallDiv, blocking), StallCause.MULTI_CYCLE) == 9, "fixed divide holds 9 extra cycles");
        check(lost(PipelineSchedule.build(smallDiv, earlyOut), StallCause.MULTI_CYCLE) == 6, "early-out divide holds 6");
        DynamicTraceRecorder.TraceResult byZero = record(".text\nmain: li $t0,100\n li $t1,0\n div $t0,$t1\n li $v0,10\n syscall\n");
        check(lost(PipelineSchedule.build(byZero, earlyOut), StallCause.MULTI_CYCLE) == 1, "divide by zero: 1 extra cycle");
        DynamicTraceRecorder.TraceResult smallMul = record(".text\nmain: li $t0,3\n li $t1,5\n mult $t0,$t1\n li $v0,10\n syscall\n");
        check(lost(PipelineSchedule.build(smallMul, earlyOut), StallCause.MULTI_CYCLE) == 1 && lost(PipelineSchedule.build(smallMul, blocking), StallCause.MULTI_CYCLE) == 3,
                "a small multiplier finishes early");
    }

    // ------------------------------------------------------------------ functional units
    static void functionalUnitsAreConfigurable() throws Exception {
        ExecuteLatencies one = ExecuteLatencies.textbookOverlapped();           // one non-pipelined multiplier
        check(one.unitCount(ExecuteLatencies.Unit.INT_MULDIV) == 1 && !one.isPipelined(ExecuteLatencies.Unit.INT_MULDIV)
                && one.isPipelined(ExecuteLatencies.Unit.FP_ADD), "defaults");
        DynamicTraceRecorder.TraceResult two = record(".text\nmain: mult $t0,$t1\n mult $t2,$t3\n li $v0,10\n syscall\n");
        check(lost(PipelineSchedule.build(two, base().withMemoryModel(one, null, null)), StallCause.STRUCTURAL) == 3, "one multiplier: second waits 3");
        ExecuteLatencies twoUnits = one.withUnit(ExecuteLatencies.Unit.INT_MULDIV, 2, false);
        check(lost(PipelineSchedule.build(two, base().withMemoryModel(twoUnits, null, null)), StallCause.STRUCTURAL) == 0, "two multipliers: no wait");
        // Three back-to-back multiplies on two units: the third waits for the first to finish (X0+4), arriving at X0+2.
        DynamicTraceRecorder.TraceResult three = record(".text\nmain: mult $t0,$t1\n mult $t2,$t3\n mult $t4,$t5\n li $v0,10\n syscall\n");
        check(lost(PipelineSchedule.build(three, base().withMemoryModel(twoUnits, null, null)), StallCause.STRUCTURAL) == 2, "third multiply waits 2");
        ExecuteLatencies pipelined = one.withUnit(ExecuteLatencies.Unit.INT_MULDIV, 1, true);
        check(lost(PipelineSchedule.build(two, base().withMemoryModel(pipelined, null, null)), StallCause.STRUCTURAL) == 0, "a pipelined multiplier accepts one per cycle");
        // An FP adder that is NOT pipelined: two independent adds (latency 2) conflict for 1 cycle.
        DynamicTraceRecorder.TraceResult fp = record(".text\nmain: add.d $f0,$f2,$f4\n add.d $f6,$f8,$f10\n li $v0,10\n syscall\n");
        check(lost(PipelineSchedule.build(fp, base().withMemoryModel(one, null, null)), StallCause.STRUCTURAL) == 0, "default FP adder is pipelined");
        check(lost(PipelineSchedule.build(fp, base().withMemoryModel(one.withUnit(ExecuteLatencies.Unit.FP_ADD, 1, false), null, null)), StallCause.STRUCTURAL) == 1,
                "non-pipelined FP adder");
        check(!one.equals(twoUnits) && !one.equals(pipelined) && one.equals(ExecuteLatencies.textbookOverlapped()), "unit configuration takes part in equality");
        try { one.withUnit(ExecuteLatencies.Unit.NONE, 1, true); throw new AssertionError("NONE accepted"); } catch (IllegalArgumentException expected) { }
    }

    // ------------------------------------------------------------------ wrong-path I-cache fetches
    static void wrongPathFetchesPolluteAndPrefetchTheICache() throws Exception {
        // Four 16-byte lines. beq (last slot of line 0) is taken to T (line 2). Predict-not-taken fetches the
        // fall-through, which is line 1 (W), so that line is already resident when `j W` later needs it. Each j also
        // fetches the next sequential instruction: `j W` fetches Done (line 3), which is later needed for real.
        String asm = ".text\nmain: addiu $t0,$zero,1\n nop\n nop\n beq $t0,$t0,T\n"
                + "W: addiu $t1,$t1,1\n addiu $t1,$t1,1\n addiu $t1,$t1,1\n j Done\n"
                + "T: nop\n nop\n nop\n j W\n"
                + "Done: li $v0,10\n syscall\n";
        DynamicTraceRecorder.TraceResult trace = record(asm);
        check(trace.entries.size() == 14, "executed path is 14 instructions, got " + trace.entries.size());
        CacheConfig icache = new CacheConfig(64, 16, 1, 10);
        PipelineConfig notTaken = ExtendedTimingTest.cfg(PipelineConfig.BranchPolicy.PREDICT_NOT_TAKEN);

        PipelineSchedule quiet = PipelineSchedule.build(trace, notTaken.withMemoryModel(ExecuteLatencies.unit(), icache, null));
        check(quiet.instructionCacheStats().misses == 4 && lost(quiet, StallCause.ICACHE_MISS) == 40, "correct path alone: 4 cold lines");
        PipelineSchedule touched = PipelineSchedule.build(trace, notTaken.withMemoryModel(ExecuteLatencies.unit(), icache.withWrongPathFetches(true), null));
        check(touched.instructionCacheStats().misses == 2 && lost(touched, StallCause.ICACHE_MISS) == 20,
                "wrong-path fetches bring in lines 1 and 3 for free, got " + touched.instructionCacheStats().misses + " misses");
        // STALL never fetches past a branch, so only the jumps' sequential fetches pollute: line 3 helps, line 1 does not.
        PipelineSchedule stalled = PipelineSchedule.build(trace, base().withMemoryModel(ExecuteLatencies.unit(), icache.withWrongPathFetches(true), null));
        check(stalled.instructionCacheStats().misses == 3, "STALL: only the jump's wrong-path fetch helps, got " + stalled.instructionCacheStats().misses);
        // Pollution changes hit/miss only; flush costs are identical.
        check(lost(touched, StallCause.CONTROL_FLUSH) == lost(quiet, StallCause.CONTROL_FLUSH), "flush cost unchanged");
    }

    static void cacheModelExtras() {
        CacheModel c = new CacheModel(new CacheConfig(64, 16, 1, 10).withWriteBack(5));
        check(c.access(0, true) == CacheModel.MISS, "cold write miss");
        check(c.access(0, false) == CacheModel.HIT, "write-allocate: now resident");
        check(c.access(64, false) == CacheModel.MISS_EVICTED_DIRTY, "the conflicting read evicts the dirty line");
        check(c.access(0, false) == CacheModel.MISS, "re-reading line 0 evicts the clean replacement (64): no further write-back");
        check(c.writebacks() == 1, "exactly one write-back");
        // Prefetch never evicts the demand line it just filled in a direct-mapped single-set cache.
        CacheModel tiny = new CacheModel(new CacheConfig(16, 16, 1, 10).withPrefetch(true));
        check(!tiny.access(0) && tiny.access(4) && tiny.prefetches() == 0, "a one-line cache cannot prefetch without evicting the demand line");
    }

    /** The panes (diagram, strips, attribution table with its extra columns) must paint every new cause. */
    static void allOptionsRender() throws Exception {
        ExecuteLatencies lat = ExecuteLatencies.textbookOverlapped().withSyscall(4).withSyscallTrap(true).withEarlyOut(true);
        PipelineConfig all = base().withMemoryModel(lat, new CacheConfig(64, 16, 1, 10).withWrongPathFetches(true),
                new CacheConfig(256, 16, 2, 10).withWriteBack(6)).withUnifiedMemory(true)
                .withSecondLevelCache(new CacheConfig(1024, 16, 4, 30)).withTlb(new CacheConfig(4096, 4096, 1, 20));
        DynamicTraceRecorder.TraceResult trace = record(".data\nd: .double 2.0\n.text\nmain: la $t0,d\n ldc1 $f2,0($t0)\n li $t1,0x7fffffff\n add $t2,$t1,$t1\n mult $t1,$t1\n mflo $t3\n beq $t1,$t1,L\n nop\nL: li $v0,1\n li $a0,3\n syscall\n li $v0,10\n syscall\n" + HANDLER);
        PipelineSchedule schedule = PipelineSchedule.build(trace, all);
        for (StallCause c : StallCause.values())
            if (c != StallCause.LOAD_USE && c != StallCause.RAW_NO_FORWARD && c != StallCause.BRANCH_OPERAND)
                check(lost(schedule, c) > 0 || c == StallCause.STRUCTURAL || c == StallCause.MULTI_CYCLE, "scenario exercises " + c);
        for (boolean dark : new boolean[] { false, true }) {
            mars.simulator.pipeline.ResearchPipelinePane pane = new mars.simulator.pipeline.ResearchPipelinePane();
            if (dark) PipelineRenderSmokeTest.toggle(pane, "Dark theme");
            pane.setSize(1300, 850);
            pane.load(trace, schedule);
            for (javax.swing.JTabbedPane tabs : PipelineRenderSmokeTest.tabbedPanes(pane))
                for (int i = 0; i < tabs.getTabCount(); i++) {
                    tabs.setSelectedIndex(i);
                    PipelineRenderSmokeTest.render(pane, "all options dark=" + dark + " tab=" + i);
                }
        }
    }

    // ------------------------------------------------------------------ consistency with everything on
    static void everythingStaysConsistent() throws Exception {
        ExecuteLatencies lat = ExecuteLatencies.textbookOverlapped().withSyscall(4).withSyscallTrap(true).withEarlyOut(true)
                .withUnit(ExecuteLatencies.Unit.INT_MULDIV, 2, false);
        PipelineConfig all = new PipelineConfig(PipelineConfig.ForwardingMode.FULL, true, PipelineConfig.BranchResolutionStage.EX,
                PipelineConfig.BranchPolicy.TWO_BIT, false, 16, lat,
                new CacheConfig(64, 16, 1, 10).withPrefetch(true).withWrongPathFetches(true),
                new CacheConfig(256, 16, 2, 10).withWriteBack(6), true, new CacheConfig(1024, 16, 4, 30),
                new CacheConfig(2 * 4096, 4096, 2, 20));
        List<DynamicTraceRecorder.TraceResult> traces = new ArrayList<DynamicTraceRecorder.TraceResult>();
        for (PipelineSamples.Sample sample : PipelineSamples.all())
            traces.add(new DynamicTraceRecorder(100000).record(PipelineSamples.assemble(sample)));
        traces.add(record(".data\nd: .double 2.0\n.text\nmain: la $t0,d\n ldc1 $f2,0($t0)\n sdc1 $f2,8($t0)\n li $t1,0x7fffffff\n add $t2,$t1,$t1\n mult $t1,$t1\n mflo $t3\n li $v0,1\n li $a0,3\n syscall\n li $v0,10\n syscall\n" + HANDLER));
        for (DynamicTraceRecorder.TraceResult trace : traces) {
            PipelineSchedule schedule = PipelineSchedule.build(trace, all);            // asserts exact accounting
            int totalLost = schedule.totalCycles() - (trace.entries.size() + 4);
            Map<StallCause, Integer> fromExplanations = new EnumMap<StallCause, Integer>(StallCause.class);
            for (StallCause c : StallCause.values()) fromExplanations.put(c, 0);
            int explained = 0;
            for (HazardExplanation e : HazardExplainer.explain(trace, schedule, all)) {
                fromExplanations.put(e.hazardType, fromExplanations.get(e.hazardType) + e.stallCycles);
                explained += e.stallCycles;
                check(e.summary != null && !e.summary.isEmpty(), "explanation text for " + e.hazardType);
            }
            for (StallCause c : StallCause.values())
                check(fromExplanations.get(c) == lost(schedule, c), "explanations disagree with statistics for " + c);
            check(explained == totalLost, "explanations account for " + explained + " of " + totalLost);
            int attributed = 0;
            for (PipelineAttribution.LineAttribution line : PipelineAttribution.build(trace, schedule, all, false).lines) attributed += line.cyclesLost;
            check(attributed == totalLost, "source attribution accounts for " + attributed + " of " + totalLost);
        }
    }
}
