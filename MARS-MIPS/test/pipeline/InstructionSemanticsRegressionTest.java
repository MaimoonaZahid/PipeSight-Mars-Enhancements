package test.pipeline;

import java.io.File;
import java.io.FileWriter;
import java.util.ArrayList;
import java.util.List;

import mars.Globals;
import mars.MIPSprogram;
import mars.ProgramStatement;
import mars.simulator.pipeline.DynamicTraceRecorder;
import mars.simulator.pipeline.InstructionInfo;
import mars.simulator.pipeline.model.PipelineConfig;
import mars.simulator.pipeline.model.PipelineSchedule;
import mars.simulator.pipeline.model.StallCause;

/**
 * Regression tests for modelling defects found during the pre-submission audit. Each case
 * assembles real MARS source, so it exercises the same path students use.
 */
public class InstructionSemanticsRegressionTest {
    public static void main(String[] args) throws Exception {
        Globals.initialize(false);
        plainJumpIsControlFlow();
        jumpCostsOneCycleInEveryResolutionStage();
        jalCostsOneCycleInEveryResolutionStage();
        jrPenaltyMatchesResolutionStage();
        jrWaitsForTargetRegister();
        accumulatingMultiplyReadsHiLo();
        fpCompareFeedsBranchOnFlag();
        loadedDoubleFeedsCompare();
        doublePairsTrackBothHalves();
        syscallResultRegister();
        recorderIsStateIndependent();
        System.out.println("InstructionSemanticsRegressionTest: PASS");
    }

    static void plainJumpIsControlFlow() throws Exception {
        InstructionInfo j = info(".text\nmain: j L\nL: nop\n", 0);
        check(j.isJump && !j.isBranch, "j must be classified as a jump");
    }

    static void jumpCostsOneCycleInEveryResolutionStage() throws Exception {
        DynamicTraceRecorder.TraceResult t = record(".text\nmain: j L\nL: nop\n nop\n", false);
        for (PipelineConfig.BranchResolutionStage s : PipelineConfig.BranchResolutionStage.values()) {
            PipelineSchedule sch = PipelineSchedule.build(t, new PipelineConfig(PipelineConfig.ForwardingMode.FULL, true,
                    s, PipelineConfig.BranchPolicy.STALL, false, 64));
            check(sch.totalCycles() == t.entries.size() + 4 + 1,
                    "j under " + s + " must cost exactly 1 cycle, total=" + sch.totalCycles());
            check(sch.statistics().cyclesLostByCause.get(StallCause.CONTROL_FLUSH) == 1, "flush attribution under " + s);
        }
    }
    static void jalCostsOneCycleInEveryResolutionStage() throws Exception {
    String asm = ".text\n"
        + "main: jal target\n"
        + "addi $v0, $zero, 10\n"
        + "syscall\n"
        + "target: nop\n"
        + "addi $v0, $zero, 10\n"
        + "syscall\n";

    DynamicTraceRecorder.TraceResult t = record(asm, false);

    for (PipelineConfig.BranchResolutionStage s : PipelineConfig.BranchResolutionStage.values()) {
        PipelineSchedule sch = PipelineSchedule.build(t, new PipelineConfig(
                PipelineConfig.ForwardingMode.FULL,
                true,
                s,
                PipelineConfig.BranchPolicy.STALL,
                false,
                64));

        check(sch.totalCycles() == t.entries.size() + 4 + 1,
                "jal under " + s + " must cost exactly 1 cycle, total=" + sch.totalCycles());

        check(sch.statistics().cyclesLostByCause.get(StallCause.CONTROL_FLUSH) == 1,
                "jal flush attribution under " + s);
    }
}
   static void jrPenaltyMatchesResolutionStage() throws Exception {
    String asm = ".text\n"
            + "jal function\n"
            + "addi $t1, $zero, 1\n"
            + "addi $v0, $zero, 10\n"
            + "syscall\n"
            + "function:\n"
            + "addi $t2, $zero, 1\n"
            + "jr $ra\n"
            + "nop\n";

    DynamicTraceRecorder.TraceResult t = record(asm, false);

    for (PipelineConfig.BranchResolutionStage s : PipelineConfig.BranchResolutionStage.values()) {
        PipelineSchedule sch = PipelineSchedule.build(t, new PipelineConfig(
                PipelineConfig.ForwardingMode.FULL,
                true,
                s,
                PipelineConfig.BranchPolicy.STALL,
                false,
                64));

        int expectedPenalty = s.ordinal() + 1;

        check(sch.statistics().cyclesLostByCause.get(StallCause.CONTROL_FLUSH)
                        == 1 + expectedPenalty,
                "jal + jr under " + s + " must cost "
                        + (1 + expectedPenalty) + " control-flush cycles");
    }
}
   static void jrWaitsForTargetRegister() throws Exception {
    String asm = ".text\n"
        + "main:\n"
        + "la $ra, target\n"
        + "jr $ra\n"
        + "nop\n"
        + "target:\n"
        + "addi $v0, $zero, 10\n"
        + "syscall\n";

    DynamicTraceRecorder.TraceResult t = record(asm, false);

    PipelineSchedule sch = PipelineSchedule.build(t, new PipelineConfig(
            PipelineConfig.ForwardingMode.FULL,
            true,
            PipelineConfig.BranchResolutionStage.ID,
            PipelineConfig.BranchPolicy.STALL,
            false,
            64));

    int actualStalls = sch.statistics().cyclesLostByCause.get(StallCause.BRANCH_OPERAND);

check(actualStalls == 1,
        "jr expected 1 BRANCH_OPERAND stall, but got " + actualStalls);
}

    static void accumulatingMultiplyReadsHiLo() throws Exception {
        InstructionInfo m = info(".text\nmain: madd $t0,$t1\n", 0);
        check(m.reads.contains(InstructionInfo.HI) && m.reads.contains(InstructionInfo.LO), "madd must read HI/LO");
        check(m.writes.contains(InstructionInfo.HI) && m.writes.contains(InstructionInfo.LO), "madd must write HI/LO");
        InstructionInfo plain = info(".text\nmain: mult $t0,$t1\n", 0);
        check(!plain.reads.contains(InstructionInfo.HI), "mult must not read HI");
    }

    static void fpCompareFeedsBranchOnFlag() throws Exception {
        InstructionInfo c = info(".text\nmain: c.eq.d $f2,$f4\n", 0);
        check(c.writes.contains(InstructionInfo.FCC), "c.eq.d must write the FP condition flag");
        check(c.reads.contains(64 + 2) && c.reads.contains(64 + 3) && c.reads.contains(64 + 4) && c.reads.contains(64 + 5),
                "c.eq.d reads both halves of both doubles");
        InstructionInfo b = info(".text\nmain: bc1t L\nL: nop\n", 0);
        check(b.reads.contains(InstructionInfo.FCC), "bc1t must read the FP condition flag");
    }

    static void loadedDoubleFeedsCompare() throws Exception {
        String asm = ".data\nx: .double 1.0\n.text\nmain: lui $s0,4097\n ldc1 $f2,0($s0)\n c.eq.d $f2,$f2\n bc1t L\n nop\nL: nop\n";
        DynamicTraceRecorder.TraceResult t = record(asm, false);
        PipelineSchedule s = PipelineSchedule.build(t, new PipelineConfig());
        check(s.statistics().cyclesLostByCause.get(StallCause.LOAD_USE) == 1, "ldc1 -> c.eq.d is a load-use hazard");
    }

    static void doublePairsTrackBothHalves() throws Exception {
        InstructionInfo l = info(".data\nx: .double 1.0\n.text\nmain: ldc1 $f2,0($s0)\n", 0);
        check(l.writes.contains(64 + 2) && l.writes.contains(64 + 3), "ldc1 writes an even/odd pair");
        InstructionInfo m = info(".text\nmain: mfc1 $t0,$f3\n", 0);
        check(m.reads.contains(64 + 3), "mfc1 reads the odd half");
    }

    static void syscallResultRegister() throws Exception {
        InstructionInfo s = info(".text\nmain: syscall\n", 0);
        check(s.writes.contains(2), "syscall must write $v0 (service result)");
    }

    /** A recording must not depend on what ran before it (verifySources used to leave the PC at the end). */
    static void recorderIsStateIndependent() throws Exception {
        String asm = ".text\nmain: li $t0,1\n addu $t1,$t0,$t0\n li $v0,10\n syscall\n";
        int first = record(asm, false).entries.size();
        File f = File.createTempFile("ind", ".asm"); f.deleteOnExit();
        FileWriter w = new FileWriter(f); w.write(asm); w.close();
        mars.simulator.pipeline.model.ReorderingAdvisor.verifySources(f, f, 1000);
        int second = record(asm, false).entries.size();
        check(first == 4 && second == first, "trace after verifySources has " + second + " entries, expected " + first);
    }

    // ----------------------------------------------------------------- helpers
    static InstructionInfo info(String asm, int index) throws Exception {
        MIPSprogram p = assemble(asm);
        ProgramStatement st = (ProgramStatement) p.getMachineList().get(index);
        return InstructionInfo.analyze(st);
    }

    static DynamicTraceRecorder.TraceResult record(String asm, boolean delayed) throws Exception {
        Globals.getSettings().setDelayedBranchingEnabledNonPersistent(delayed);
        return new DynamicTraceRecorder(10000).record(assemble(asm));
    }

    static MIPSprogram assemble(String asm) throws Exception {
        File f = File.createTempFile("sem", ".asm");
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
