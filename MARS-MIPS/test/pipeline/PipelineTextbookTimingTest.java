package test.pipeline;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import mars.Globals;
import mars.ProgramStatement;
import mars.mips.instructions.BasicInstruction;
import mars.simulator.pipeline.DynamicTraceRecorder;
import mars.simulator.pipeline.model.PipelineConfig;
import mars.simulator.pipeline.model.PipelineSchedule;
import mars.simulator.pipeline.model.StallCause;

/** Textbook timing checks using synthetic traces; no program is assembled or executed. */
public final class PipelineTextbookTimingTest {
    private static final int BASE = 0x00400000;

    public static void main(String[] args) {
        Globals.initialize(false);
        independentInstructions();
        aluDependencies();
        loadDependencies();
        separatedDependency();
        branchOperands();
        controlPenalties();
        loopAccounting();
        randomAccountingAndMonotonicity();
        System.out.println("PipelineTextbookTimingTest: PASS");
    }

    private static void independentInstructions() {
        PipelineSchedule s = schedule("nop", "addi", "sll", "syscall");
        // Four independent instructions fill IF/ID/EX/MEM/WB, so total time is N+4 = 8.
        expectCycles(s, 8, "independent N+4");
        expectLost(s, 0, "independent instructions have no lost cycles");
    }

    private static void aluDependencies() {
        PipelineSchedule full = schedule(config(PipelineConfig.ForwardingMode.FULL, true), "add", "add");
        // EX-to-EX forwarding supplies the immediately following add with no bubble.
        expectLost(full, 0, "FULL add/add");
        PipelineSchedule noneFirst = schedule(config(PipelineConfig.ForwardingMode.NONE, true), "add", "add");
        // Without forwarding, EX and MEM pass before WB writes in the first half: two stalls.
        expectLost(noneFirst, 2, "NONE first-half add/add");
        PipelineSchedule noneSecond = schedule(config(PipelineConfig.ForwardingMode.NONE, false), "add", "add");
        // If WB writes in the second half, the consumer waits one additional cycle: three stalls.
        expectLost(noneSecond, 3, "NONE second-half add/add");
    }

    private static void loadDependencies() {
        PipelineConfig full = config(PipelineConfig.ForwardingMode.FULL, true);
        PipelineSchedule loadAdd = schedule(full, "lw", "add");
        // A load value is unavailable until MEM, so an EX consumer needs one load-use bubble.
        expectLost(loadAdd, 1, "FULL lw/add");
        PipelineSchedule loadStoreData = schedule(full, "lw", "sw");
        // The loaded store data can be forwarded from MEM to MEM, so this costs zero bubbles.
        expectLost(loadStoreData, 0, "FULL lw/sw data");
        PipelineSchedule loadStoreBase = schedule(full, "lw", "swbase");
        // A store address is needed in EX, so a loaded base still has the one-cycle load-use stall.
        expectLost(loadStoreBase, 1, "FULL lw/sw base");
    }

    private static void separatedDependency() {
        PipelineSchedule full = schedule(config(PipelineConfig.ForwardingMode.FULL, true), "lw", "nop", "add");
        // One independent instruction separates the load and EX consumer; full forwarding needs zero stalls.
        expectLost(full, 0, "FULL lw/nop/add");
        PipelineSchedule none = schedule(config(PipelineConfig.ForwardingMode.NONE, true), "lw", "nop", "add");
        // With no forwarding, the one-gap producer is still in MEM when the consumer reaches ID: one stall.
        expectLost(none, 1, "NONE lw/nop/add");
    }

    private static void branchOperands() {
        PipelineConfig id = new PipelineConfig(PipelineConfig.ForwardingMode.FULL, true,
                PipelineConfig.BranchResolutionStage.ID, PipelineConfig.BranchPolicy.PREDICT_NOT_TAKEN,
                false, 8);
        PipelineSchedule alu = schedule(id, "add", "beqnt");
        // ID resolution cannot consume an ALU result produced in the immediately preceding EX cycle: one stall.
        expectLost(alu, 1, "ID branch after ALU");
        PipelineSchedule load = schedule(id, "lw", "beqnt");
        // A branch immediately after a load waits while the load occupies EX and MEM: two stalls.
        expectLost(load, 2, "ID branch after load");
        PipelineSchedule loadGap = schedule(id, "lw", "nop", "beqnt");
        // With one instruction between them, the load is only one cycle too early for ID forwarding: one stall.
        expectLost(loadGap, 1, "ID branch after separated load");
    }

    private static void controlPenalties() {
        for (PipelineConfig.BranchResolutionStage stage : PipelineConfig.BranchResolutionStage.values()) {
            PipelineConfig c = new PipelineConfig(PipelineConfig.ForwardingMode.FULL, true, stage,
                    PipelineConfig.BranchPolicy.PREDICT_NOT_TAKEN, false, 8);
            int distance = stage.ordinal() + 1;
            PipelineSchedule taken = schedule(c, "beqt", "nop", "nop");
            // Predict-not-taken mispredicts the taken branch; the resolve-stage distance is 1/2/3 bubbles.
            expectLost(taken, distance, "taken penalty " + stage);
            PipelineSchedule correct = schedule(c, "beqnt", "nop", "nop");
            // A not-taken branch agrees with predict-not-taken, so it adds no control bubbles.
            expectLost(correct, 0, "correct not-taken prediction " + stage);
        }
    }

    private static void loopAccounting() {
        List<DynamicTraceRecorder.TraceEntry> e = new ArrayList<DynamicTraceRecorder.TraceEntry>();
        e.add(entry(0, "addi", false, null));
        for (int iteration = 0; iteration < 5; iteration++) {
            e.add(entry(e.size(), "addi", false, null));
            e.add(entry(e.size(), "bne", iteration < 4, null));
        }
        e.add(entry(e.size(), "addi", false, null));
        e.add(entry(e.size(), "syscall", false, null));
        PipelineSchedule s = PipelineSchedule.build(DynamicTraceRecorder.TraceResult.synthetic(e),
                config(PipelineConfig.ForwardingMode.FULL, true));
        // The dynamic trace has the five loop iterations; all attributed cycles must equal total-(N+4).
        expectLost(s, s.totalCycles() - (e.size() + 4), "five-iteration loop accounting");
    }

    private static void randomAccountingAndMonotonicity() {
        Random random = new Random(0x5EED);
        PipelineConfig full = config(PipelineConfig.ForwardingMode.FULL, true);
        PipelineConfig none = config(PipelineConfig.ForwardingMode.NONE, true);
        for (int trial = 0; trial < 500; trial++) {
            int n = 1 + random.nextInt(30);
            String[] program = new String[n];
            for (int i = 0; i < n; i++) {
                switch (random.nextInt(5)) {
                    case 0: program[i] = "add"; break;
                    case 1: program[i] = "addi"; break;
                    case 2: program[i] = "lw"; break;
                    case 3: program[i] = "sw"; break;
                    default: program[i] = "nop"; break;
                }
            }
            PipelineSchedule f = schedule(full, program);
            PipelineSchedule no = schedule(none, program);
            // Every attributed cause must partition exactly the cycles beyond the N+4 ideal.
            expectLost(f, f.totalCycles() - (n + 4), "random FULL accounting trial " + trial);
            expectLost(no, no.totalCycles() - (n + 4), "random NONE accounting trial " + trial);
            // Forwarding cannot increase a straight-line schedule's cycle count.
            check(f.totalCycles() <= no.totalCycles(), "FULL exceeded NONE at trial " + trial);
        }
    }

    private static PipelineSchedule schedule(String... names) { return schedule(config(PipelineConfig.ForwardingMode.FULL, true), names); }
    private static PipelineSchedule schedule(PipelineConfig config, String... names) {
        List<DynamicTraceRecorder.TraceEntry> entries = new ArrayList<DynamicTraceRecorder.TraceEntry>();
        for (int i = 0; i < names.length; i++)
            entries.add(entry(i, names[i], names[i].equals("beqt"), null));
        return PipelineSchedule.build(DynamicTraceRecorder.TraceResult.synthetic(entries), config);
    }

    private static PipelineConfig config(PipelineConfig.ForwardingMode mode, boolean firstHalf) {
        return new PipelineConfig(mode, firstHalf, PipelineConfig.BranchResolutionStage.EX,
                PipelineConfig.BranchPolicy.STALL, false, 8);
    }

    private static DynamicTraceRecorder.TraceEntry entry(int index, String name, boolean taken, Integer target) {
        int[] operands;
        if (name.equals("add")) operands = new int[] {1, 2, 3};
        else if (name.equals("addi")) operands = new int[] {1, 1, 1};
        else if (name.equals("lw")) operands = new int[] {1, 0, 2};
        else if (name.equals("sw")) operands = new int[] {1, 0, 2};
        else if (name.equals("swbase")) { name = "sw"; operands = new int[] {2, 0, 1}; }
        else if (name.equals("beqt")) { name = "beq"; operands = new int[] {0, 0, 1}; }
        else if (name.equals("beqnt")) { name = "beq"; operands = new int[] {0, 1, 1}; }
        else if (name.equals("bne")) operands = new int[] {1, 0, -1};
        else if (name.equals("sll")) operands = new int[] {0, 0, 0};
        else if (name.equals("syscall")) operands = new int[0];
        else operands = new int[0];
        ProgramStatement statement = instruction(name, BASE + index * 4, operands);
        return DynamicTraceRecorder.TraceEntry.synthetic(index + 1, BASE + index * 4, statement,
                false, (name.equals("beq") || name.equals("bne")) ? Boolean.valueOf(taken) : null, target);
    }

    private static ProgramStatement instruction(String name, int pc, int[] operands) {
        BasicInstruction instruction = (BasicInstruction) Globals.instructionSet.matchOperator(name).get(0);
        String mask = instruction.getOperationMask();
        int binary = 0;
        int[] seen = new int[3];
        for (int position = 0; position < mask.length(); position++) {
            char bit = mask.charAt(position);
            int value;
            if (bit == '0' || bit == '1') value = bit - '0';
            else {
                int operand = bit == 'f' ? 0 : bit == 's' ? 1 : 2;
                int width = 0;
                for (int j = position; j < mask.length() && mask.charAt(j) == bit; j++) width++;
                int fromLeft = seen[operand]++;
                int fieldBit = width - fromLeft - 1;
                value = (operands[operand] >> fieldBit) & 1;
            }
            if (value != 0) binary |= 1 << (31 - position);
        }
        return new ProgramStatement(binary, pc);
    }

    private static void expectCycles(PipelineSchedule schedule, int expected, String label) {
        check(schedule.totalCycles() == expected, label + ": expected cycles " + expected
                + ", got " + schedule.totalCycles());
    }
    private static void expectLost(PipelineSchedule schedule, int expected, String label) {
        int actual = 0;
        for (Integer value : schedule.statistics().cyclesLostByCause.values()) actual += value;
        check(actual == expected, label + ": expected stalls " + expected + ", got " + actual
                + " cycles=" + schedule.totalCycles() + " causes=" + schedule.statistics().cyclesLostByCause);
    }
    private static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
}
