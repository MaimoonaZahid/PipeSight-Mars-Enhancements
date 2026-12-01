package test.pipeline;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import mars.Globals;
import mars.MIPSprogram;
import mars.ProgramStatement;
import mars.mips.hardware.Memory;
import mars.simulator.pipeline.DynamicTraceRecorder;

/** Integration tests that assemble fixtures and execute them in MARS. */
public class DynamicTraceRecorderTest {
    public static void main(String[] args) throws Exception {
        Globals.initialize(false);
        testFixture("straight_line.asm", false, new int[] {0, 4, 8});
        testLoopRunsFiveTimes();
        testFixture("taken_branch.asm", false, new int[] {0, 4, 12, 16});
        testFixture("not_taken_branch.asm", false, new int[] {0, 4, 8, 12});
        testFixture("jal_jr.asm", false, new int[] {0, 16, 20, 4, 8, 12});
        testDelaySlot();
        testInstructionCap();
        System.out.println("DynamicTraceRecorderTest: PASS");
    }

    private static void testLoopRunsFiveTimes() throws Exception {
        DynamicTraceRecorder.TraceResult result = record("loop_5.asm", false, 100);
        assertPcs(result, new int[] {0, 4, 8, 4, 8, 4, 8, 4, 8, 4, 8, 12, 16});
        check(result.completed && !result.truncated, "loop should complete");
    }

    private static void testDelaySlot() throws Exception {
        DynamicTraceRecorder.TraceResult result = record("delay_slot.asm", true, 100);
        assertPcs(result, new int[] {0, 4, 8, 12, 16});
        check(result.entries.get(2).isDelaySlot, "instruction at PC+8 should be the delay slot");
        check(Boolean.TRUE.equals(result.entries.get(1).isTaken()), "branch should be taken: taken="
                + result.entries.get(1).isTaken() + " target=" + result.entries.get(1).target()
                + " delay=" + result.entries.get(2).isDelaySlot + " stmt="
                + result.entries.get(1).statement.getPrintableBasicAssemblyStatement());
        check(result.entries.get(1).target().intValue() == Memory.textBaseAddress + 12,
                "branch target");
    }

    private static void testInstructionCap() throws Exception {
        DynamicTraceRecorder.TraceResult result = record("loop_5.asm", false, 3);
        check(result.entries.size() == 3 && result.truncated,
                "instruction cap should truncate the trace");
    }

    private static void testFixture(String name, boolean delayed, int[] offsets) throws Exception {
        DynamicTraceRecorder.TraceResult result = record(name, delayed, 100);
        assertPcs(result, offsets);
        check(result.completed && !result.truncated, name + " should complete");
    }

    private static DynamicTraceRecorder.TraceResult record(String name, boolean delayed, int cap)
            throws Exception {
        Globals.getSettings().setDelayedBranchingEnabledNonPersistent(delayed);
        MIPSprogram program = assemble(name);
        return new DynamicTraceRecorder(cap).record(program);
    }

    private static MIPSprogram assemble(String name) throws Exception {
        File fixture = new File("MARS-MIPS/test/fixtures/" + name);
        MIPSprogram program = new MIPSprogram();
        program.readSource(fixture.getPath());
        program.tokenize();
        ArrayList programs = new ArrayList();
        programs.add(program);
        program.assemble(programs, true);
        return program;
    }

    private static void assertPcs(DynamicTraceRecorder.TraceResult result, int[] offsets) {
        check(result.entries.size() == offsets.length,
                "expected " + offsets.length + " instructions, got " + result.entries.size());
        for (int i = 0; i < offsets.length; i++) {
            int expected = Memory.textBaseAddress + offsets[i];
            check(result.entries.get(i).pc == expected,
                    "PC at sequence " + (i + 1) + ": expected " + hex(expected)
                            + ", got " + hex(result.entries.get(i).pc));
            check(result.entries.get(i).sequence == i + 1, "sequence number");
            check(result.entries.get(i).statement != null, "statement should be recorded");
        }
    }

    private static String hex(int value) {
        return Integer.toHexString(value);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
