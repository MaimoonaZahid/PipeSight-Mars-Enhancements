package test.pipeline;

import java.io.File;
import java.io.FileWriter;
import java.util.ArrayList;

import mars.Globals;
import mars.MIPSprogram;
import mars.simulator.pipeline.DynamicTraceRecorder;
import mars.simulator.pipeline.PipelineStory;
import mars.simulator.pipeline.model.PipelineConfig;
import mars.simulator.pipeline.model.PipelineSchedule;

/**
 * A student must never be shown a partial run as if it were the whole program, and a crashing
 * program must produce MARS's real error text, not a blank or "null" message.
 */
public class TraceCompletenessTest {
    public static void main(String[] args) throws Exception {
        Globals.initialize(false);
        // 1. Complete run: no reason, no banner.
        DynamicTraceRecorder.TraceResult ok = record(".text\nmain: li $t0,1\n li $v0,10\n syscall\n", 1000);
        check(ok.incompleteReason() == null, "complete run must have no incomplete reason");
        check(PipelineStory.incompleteBanner(ok).isEmpty(), "complete run must have no banner");
        check(!PipelineStory.summary(ok, PipelineSchedule.build(ok, new PipelineConfig())).contains("INCOMPLETE"),
                "complete summary must not say INCOMPLETE");

        // 2. Infinite loop hits the cap: truncated, and the count is stated.
        DynamicTraceRecorder.TraceResult loop = record(".text\nmain: j main\n", 500);
        check(loop.truncated, "infinite loop must be truncated");
        String reason = loop.incompleteReason();
        check(reason != null && reason.contains("500"), "truncation reason must give the cap: " + reason);
        check(PipelineStory.incompleteBanner(loop).startsWith("INCOMPLETE RUN"), "banner for truncated run");
        check(PipelineStory.summary(loop, PipelineSchedule.build(loop, new PipelineConfig())).startsWith("INCOMPLETE RUN"),
                "summary must lead with the warning");

        // 3. Crash: MARS's own message, never null/blank.
        DynamicTraceRecorder.TraceResult crash = record(".text\nmain: li $t0,1\n lw $t1,1($t0)\n", 1000);
        check(crash.exception != null, "unaligned load must raise");
        String msg = crash.incompleteReason();
        check(msg != null && msg.contains("not aligned") && !msg.contains("null"), "crash reason must carry MARS text: " + msg);

        // 4. Neither truncated nor excepted but unfinished (e.g. input syscall at EOF).
        DynamicTraceRecorder.TraceResult stopped = record(".text\nmain: li $v0,5\n syscall\n li $v0,10\n syscall\n", 1000);
        if (!stopped.completed) check(stopped.incompleteReason() != null, "unfinished run must be reported");
        restoreKeepsMarsRunnable();
        System.out.println("TraceCompletenessTest: PASS");
    }

    /** After the analyzer records, MARS's own Run must still execute the student's program. */
    static void restoreKeepsMarsRunnable() throws Exception {
        File f = File.createTempFile("restore", ".asm"); f.deleteOnExit();
        FileWriter w = new FileWriter(f);
        w.write(".data\nv: .word 7\n.text\nmain: lui $s0,4097\n lw $t0,0($s0)\n addiu $t1,$t0,5\n li $v0,10\n syscall\n");
        w.close();
        MIPSprogram p = new MIPSprogram();
        p.readSource(f.getPath()); p.tokenize();
        ArrayList<MIPSprogram> programs = new ArrayList<MIPSprogram>(); programs.add(p);
        p.assemble(programs, true);
        new DynamicTraceRecorder(1000).record(p);
        // Without the restore step Run succeeds but computes nothing ($t1 stays 0).
        DynamicTraceRecorder.restoreAssembledState(p, programs, true, false);
        Globals.program = p;
        mars.mips.hardware.RegisterFile.initializeProgramCounter(true);
        check(p.simulate(1000), "program should finish after restore");
        int t1 = mars.mips.hardware.RegisterFile.getRegisters()[9].getValue();
        check(t1 == 12, "MARS Run after analysis must compute $t1 = 7 + 5 = 12, got " + t1);
    }

    static DynamicTraceRecorder.TraceResult record(String asm, int cap) throws Exception {
        File f = File.createTempFile("complete", ".asm"); f.deleteOnExit();
        FileWriter w = new FileWriter(f); w.write(asm); w.close();
        MIPSprogram p = new MIPSprogram();
        p.readSource(f.getPath()); p.tokenize();
        ArrayList<MIPSprogram> l = new ArrayList<MIPSprogram>(); l.add(p);
        p.assemble(l, true);
        return new DynamicTraceRecorder(cap).record(p);
    }
    static void check(boolean c, String m) { if (!c) throw new AssertionError(m); }
}
