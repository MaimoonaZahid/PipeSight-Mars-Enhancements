package test.pipeline;

import java.io.File;
import java.io.FileWriter;
import java.util.ArrayList;
import java.util.List;

import mars.Globals;
import mars.MIPSprogram;
import mars.ProgramStatement;
import mars.simulator.pipeline.DynamicTraceRecorder;
import mars.simulator.pipeline.model.PipelineAttribution;
import mars.simulator.pipeline.model.PipelineConfig;
import mars.simulator.pipeline.model.PipelineConfig.BranchPolicy;
import mars.simulator.pipeline.model.PipelineConfig.BranchResolutionStage;
import mars.simulator.pipeline.model.PipelineConfig.ForwardingMode;
import mars.simulator.pipeline.model.PipelineSchedule;
import mars.simulator.pipeline.model.PipelineStage;
import mars.simulator.pipeline.model.ReorderingAdvisor;
import mars.simulator.pipeline.model.StallCause;

/**
 * Hand-computed expected cycle counts (textbook five-stage pipeline). Every number below
 * was derived on paper first: cycles = N + 4 + stall/flush bubbles.
 */
public class PipelineGroundTruthTest {
    static int failures = 0;

    public static void main(String[] args) throws Exception {
        Globals.initialize(false);
        String loop = ".text\nmain: li $t0, 10\nL: addi $t0,$t0,-1\n bne $t0,$zero,L\n li $v0,10\n syscall\n";
        DynamicTraceRecorder.TraceResult t = rec(loop, false);                 // N = 23, branches T*9 N
        eq("loop STALL (every branch pays 2)", cycles(t, ForwardingMode.FULL, true, BranchResolutionStage.EX, BranchPolicy.STALL, false), 23 + 4 + 10 * 2);
        eq("loop predict-not-taken (9 taken pay 2)", cycles(t, ForwardingMode.FULL, true, BranchResolutionStage.EX, BranchPolicy.PREDICT_NOT_TAKEN, false), 23 + 4 + 9 * 2);
        eq("loop 1-bit (first taken + exit mispredict)", cycles(t, ForwardingMode.FULL, true, BranchResolutionStage.EX, BranchPolicy.ONE_BIT, false), 23 + 4 + 2 * 2);
        eq("loop 2-bit (first taken + exit mispredict)", cycles(t, ForwardingMode.FULL, true, BranchResolutionStage.EX, BranchPolicy.TWO_BIT, false), 23 + 4 + 2 * 2);

        DynamicTraceRecorder.TraceResult nt = rec(".text\nmain: li $t0,1\n li $t1,2\n beq $t0,$t1,X\n beq $t0,$t1,X\n beq $t0,$t1,X\n li $v0,10\n syscall\nX: nop\n", false);
        eq("3 not-taken beq, STALL pays 3x2", cycles(nt, ForwardingMode.FULL, true, BranchResolutionStage.EX, BranchPolicy.STALL, false), 7 + 4 + 6);
        eq("3 not-taken beq, predict-not-taken free", cycles(nt, ForwardingMode.FULL, true, BranchResolutionStage.EX, BranchPolicy.PREDICT_NOT_TAKEN, false), 7 + 4);

        // addi $t0 immediately before beq reading $t0, branch resolved in ID. li $v0 -> syscall is also a RAW.
        DynamicTraceRecorder.TraceResult b = rec(".text\nmain: li $t0,1\n addi $t0,$t0,1\n beq $t0,$zero,X\n li $v0,10\n syscall\nX: nop\n", false);
        eq("branch in ID, no forwarding: 2+2+2 stalls", cycles(b, ForwardingMode.NONE, true, BranchResolutionStage.ID, BranchPolicy.PREDICT_NOT_TAKEN, false), 5 + 4 + 6);
        eq("branch in ID, full forwarding: 1 stall", cycles(b, ForwardingMode.FULL, true, BranchResolutionStage.ID, BranchPolicy.PREDICT_NOT_TAKEN, false), 5 + 4 + 1);
        eq("branch in ID, EX/MEM only: 1 stall", cycles(b, ForwardingMode.EX_MEM_ONLY, true, BranchResolutionStage.ID, BranchPolicy.PREDICT_NOT_TAKEN, false), 5 + 4 + 1);

        // producer three instructions before the consumer: needs a same-cycle register-file write.
        DynamicTraceRecorder.TraceResult d3 = rec(".text\nmain: addi $t0,$zero,1\n nop\n nop\n add $t1,$t0,$t0\n li $v0,10\n syscall\n", false);
        eq("dist-3 RAW, full fwd, write-first-half", cycles(d3, ForwardingMode.FULL, true, BranchResolutionStage.EX, BranchPolicy.STALL, false), 6 + 4);
        eq("dist-3 RAW, full fwd, NO same-cycle write", cycles(d3, ForwardingMode.FULL, false, BranchResolutionStage.EX, BranchPolicy.STALL, false), 6 + 4 + 1);
        eq("dist-3 RAW, no fwd, write-first-half (2 for li->syscall)", cycles(d3, ForwardingMode.NONE, true, BranchResolutionStage.EX, BranchPolicy.STALL, false), 6 + 4 + 2);

        // Chain of dependent addi: only the YOUNGEST writer matters, so EX/MEM forwarding suffices.
        DynamicTraceRecorder.TraceResult ch = rec(".text\nmain: addi $t0,$zero,1\n addi $t0,$t0,1\n addi $t0,$t0,1\n addi $t0,$t0,1\n li $v0,10\n syscall\n", false);
        eq("dependent chain, EX/MEM-only forwarding: no stalls", cycles(ch, ForwardingMode.EX_MEM_ONLY, true, BranchResolutionStage.EX, BranchPolicy.STALL, false), 6 + 4);
        eq("dependent chain, no forwarding: 4 x 2 stalls", cycles(ch, ForwardingMode.NONE, true, BranchResolutionStage.EX, BranchPolicy.STALL, false), 6 + 4 + 8);

        // Delay slot: slot hides one penalty cycle; slot instruction survives mispredict flush.
        DynamicTraceRecorder.TraceResult dl = rec(".text\nmain: li $t0,3\nL: addi $t0,$t0,-1\n bne $t0,$zero,L\n nop\n li $v0,10\n syscall\n", true); // N = 12
        eq("delay slot, EX resolution, 3 branches x (2-1)", cycles(dl, ForwardingMode.FULL, true, BranchResolutionStage.EX, BranchPolicy.STALL, true), 12 + 4 + 3);
        eq("delay slot, MEM resolution, 3 branches x (3-1)", cycles(dl, ForwardingMode.FULL, true, BranchResolutionStage.MEM, BranchPolicy.STALL, true), 12 + 4 + 6);

        // Load-use shown in the right cycle: lw occupies EX in the cycle the consumer waits in ID.
        DynamicTraceRecorder.TraceResult lu = rec(".data\nw: .word 1\n.text\nmain: la $s0,w\n lw $t0,0($s0)\n add $t1,$t0,$t0\n li $v0,10\n syscall\n", false);
        PipelineSchedule s = PipelineSchedule.build(lu, new PipelineConfig(ForwardingMode.FULL, true, BranchResolutionStage.EX, BranchPolicy.STALL, false, 8));
        int lw = -1, bubbleCycle = -1;
        for (int i = 0; i < lu.entries.size(); i++) if (lu.entries.get(i).statement.getBasicAssemblyStatement().startsWith("lw")) lw = i;
        for (int c = 0; c < s.totalCycles(); c++) if (s.cell(c, PipelineStage.EX).cause == StallCause.LOAD_USE) bubbleCycle = c;
        check(bubbleCycle > 0, "load-use bubble exists");
        eq("lw sits in EX the cycle BEFORE the load-use bubble", s.cell(bubbleCycle - 1, PipelineStage.EX).instructionIndex, lw);
        eq("lw sits in MEM during the load-use bubble", s.cell(bubbleCycle, PipelineStage.MEM).instructionIndex, lw);
        eq("exactly one load-use stall", s.statistics().cyclesLostByCause.get(StallCause.LOAD_USE).intValue(), 1);

        // A branch whose resolution coincides with a data stall on the instruction behind it must still pay.
        DynamicTraceRecorder.TraceResult co = rec(".text\nmain: addi $t0,$zero,1\n beq $zero,$zero,X\nX: add $t2,$t0,$t0\n li $v0,10\n syscall\n", false);
        PipelineSchedule cs = PipelineSchedule.build(co, new PipelineConfig(ForwardingMode.NONE, true, BranchResolutionStage.EX, BranchPolicy.STALL, false, 8));
        check(cs.statistics().cyclesLostByCause.get(StallCause.CONTROL_FLUSH).intValue() >= 1, "branch penalty must not be skipped by a coincident data stall");

        // sdc1 writes 8 bytes: a word load at +4 overlaps it, so a MEMORY edge is mandatory.
        List<DynamicTraceRecorder.TraceEntry> blk = block(".text\n sdc1 $f2, 0($s0)\n lw $t0, 4($s0)\n");
        boolean memEdge = false;
        for (ReorderingAdvisor.DependencyEdge e : ReorderingAdvisor.buildGraph(blk).edges) memEdge |= e.kind == ReorderingAdvisor.EdgeKind.MEMORY;
        check(memEdge, "sdc1 0($s0) and lw 4($s0) overlap and must stay ordered");

        // verifySources: the old verify() ran the candidate twice and always said "equivalent".
        File orig = tmp(".text\nmain: li $t0,5\n li $t1,7\n add $t2,$t0,$t1\n li $v0,10\n syscall\n");
        File good = tmp(".text\nmain: li $t1,7\n li $t0,5\n add $t2,$t0,$t1\n li $v0,10\n syscall\n");
        File bad  = tmp(".text\nmain: li $t0,5\n li $t1,8\n add $t2,$t0,$t1\n li $v0,10\n syscall\n");
        check(ReorderingAdvisor.verifySources(orig, good, 1000).equivalent, "legal reorder must verify");
        check(!ReorderingAdvisor.verifySources(orig, bad, 1000).equivalent, "changed program must NOT verify");

        // Attribution with counterfactuals must scale: 3000-iteration loop.
        DynamicTraceRecorder.TraceResult big = rec(".text\nmain: li $t0,3000\nL: addi $t0,$t0,-1\n bne $t0,$zero,L\n li $v0,10\n syscall\n", false);
        PipelineConfig cfg = new PipelineConfig();
        long start = System.currentTimeMillis();
        PipelineAttribution.build(big, PipelineSchedule.build(big, cfg), cfg, true);
        long ms = System.currentTimeMillis() - start;
        check(ms < 15000, "attribution with counterfactuals took " + ms + " ms");

        if (failures > 0) throw new AssertionError(failures + " ground-truth check(s) failed");
        System.out.println("PipelineGroundTruthTest: PASS (attribution " + ms + " ms)");
    }

    static int cycles(DynamicTraceRecorder.TraceResult t, ForwardingMode f, boolean firstHalf, BranchResolutionStage st, BranchPolicy bp, boolean delay) {
        return PipelineSchedule.build(t, new PipelineConfig(f, firstHalf, st, bp, delay, 64)).totalCycles();
    }
    static void eq(String what, int actual, int expected) {
        if (actual != expected) { failures++; System.out.println("FAIL " + what + ": expected " + expected + " got " + actual); }
    }
    static void check(boolean ok, String what) { if (!ok) { failures++; System.out.println("FAIL " + what); } }
    static File tmp(String asm) throws Exception {
        File f = File.createTempFile("gtruth", ".asm"); f.deleteOnExit();
        FileWriter w = new FileWriter(f); w.write(asm); w.close(); return f;
    }
    static DynamicTraceRecorder.TraceResult rec(String asm, boolean delayed) throws Exception {
        Globals.getSettings().setDelayedBranchingEnabledNonPersistent(delayed);
        MIPSprogram p = new MIPSprogram(); p.readSource(tmp(asm).getPath()); p.tokenize();
        ArrayList l = new ArrayList(); l.add(p); p.assemble(l, true);
        return new DynamicTraceRecorder(1000000).record(p);
    }
    static List<DynamicTraceRecorder.TraceEntry> block(String asm) throws Exception {
        Globals.getSettings().setDelayedBranchingEnabledNonPersistent(false);
        MIPSprogram p = new MIPSprogram(); p.readSource(tmp(asm).getPath()); p.tokenize();
        ArrayList l = new ArrayList(); l.add(p); p.assemble(l, true);
        List<DynamicTraceRecorder.TraceEntry> out = new ArrayList<DynamicTraceRecorder.TraceEntry>();
        ArrayList machine = p.getMachineList();
        for (int i = 0; i < machine.size(); i++) {
            ProgramStatement st = (ProgramStatement) machine.get(i);
            out.add(DynamicTraceRecorder.TraceEntry.synthetic(i + 1, st.getAddress(), st, false, null, null));
        }
        return out;
    }
}
