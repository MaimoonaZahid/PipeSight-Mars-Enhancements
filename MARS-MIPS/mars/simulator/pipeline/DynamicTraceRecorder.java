package mars.simulator.pipeline;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Observable;
import java.util.Observer;

import mars.Globals;
import mars.MIPSprogram;
import mars.ProcessingException;
import mars.ProgramStatement;
import mars.mips.hardware.AccessNotice;
import mars.mips.hardware.AddressErrorException;
import mars.mips.hardware.Coprocessor0;
import mars.mips.hardware.Coprocessor1;
import mars.mips.hardware.Memory;
import mars.mips.hardware.MemoryAccessNotice;
import mars.mips.hardware.RegisterFile;
import mars.mips.instructions.BasicInstruction;

/**
 * Records the dynamic instruction stream produced by MARS's real simulator.
 *
 * <p>Instruction fetches and data accesses are observed through MARS's
 * existing {@link Memory} observer mechanism, the same mechanism used by
 * {@code MipsXray}. Instruction execution is never reimplemented here.</p>
 *
 * <p>MARS is singleton-based. To make recording repeatable and to avoid
 * leaving simulated state behind, recording resets memory, GPR/HI/LO, CP0,
 * and CP1 to their MARS reset state in the {@code finally} block. The caller
 * must reassemble the program before using it again. The recorder removes its
 * observer and restores {@link Globals#program}; it does not alter the
 * delayed-branch setting.</p>
 */
public final class DynamicTraceRecorder implements Observer {
    public static final int DEFAULT_INSTRUCTION_CAP = 1000000;

    private final int instructionCap;
    private final List<TraceEntry> entries = new ArrayList<TraceEntry>();
    private TraceEntry lastEntry;
    private TraceEntry pendingDelayedBranch;
    private boolean delayedBranching;
    private MIPSprogram oldProgram;
    private boolean observing;

    public DynamicTraceRecorder() {
        this(DEFAULT_INSTRUCTION_CAP);
    }

    public DynamicTraceRecorder(int instructionCap) {
        if (instructionCap <= 0) {
            throw new IllegalArgumentException("instruction cap must be positive");
        }
        this.instructionCap = instructionCap;
    }

    /** Execute an assembled program and return its dynamic trace. */
    public TraceResult record(MIPSprogram program) {
        if (program == null) {
            throw new IllegalArgumentException("program must not be null");
        }
        entries.clear();
        lastEntry = null;
        pendingDelayedBranch = null;
        delayedBranching = Globals.getSettings().getDelayedBranchingEnabled();
        oldProgram = Globals.program;
        ProcessingException exception = null;
        boolean completed = false;
        try {
            Globals.program = program;
            // A trace must depend only on the program, never on what ran before it: start from a
            // clean register file and the program's entry point.
            RegisterFile.resetRegisters();
            Coprocessor0.resetRegisters();
            Coprocessor1.resetRegisters();
            RegisterFile.initializeProgramCounter(Globals.getSettings().getStartAtMain());
            Memory memory = Memory.getInstance();
            memory.addObserver(this);
            observing = true;
            completed = program.simulate(instructionCap);
        } catch (ProcessingException pe) {
            exception = pe;
        } finally {
            if (observing) {
                Memory.getInstance().deleteObserver(this);
                observing = false;
            }
            finishControlInference();
            resetSimulatorState();
            Globals.program = oldProgram;
        }
        boolean truncated = !completed && exception == null && entries.size() >= instructionCap;
        return new TraceResult(entries, truncated, exception, completed, delayedBranching);
    }

    @Override
    public void update(Observable resource, Object argument) {
        if (!(argument instanceof MemoryAccessNotice)) {
            return;
        }
        MemoryAccessNotice notice = (MemoryAccessNotice) argument;
        if (!notice.accessIsFromMIPS()) {
            return;
        }
        int address = notice.getAddress();
        if (notice.getAccessType() == AccessNotice.READ
                && (Memory.inTextSegment(address) || Memory.inKernelTextSegment(address))) {
            recordFetch(address);
        } else if (lastEntry != null && lastEntry.effectiveMemoryAddress == null) {
            lastEntry.effectiveMemoryAddress = Integer.valueOf(address);
        }
    }

    private void recordFetch(int pc) {
        if (entries.size() >= instructionCap) {
            return;
        }
        ProgramStatement statement;
        try {
            statement = Memory.getInstance().getStatementNoNotify(pc);
        } catch (AddressErrorException e) {
            return;
        }
        if (statement == null) {
            return;
        }

        boolean inDelaySlot = delayedBranching && mars.simulator.Simulator.inDelaySlot();
        if (pendingDelayedBranch != null && lastEntry != pendingDelayedBranch) {
            resolveControl(pendingDelayedBranch, pc);
            pendingDelayedBranch = null;
        }
        if (lastEntry != null && isControlTransfer(lastEntry.statement)) {
            if (delayedBranching && inDelaySlot) {
                lastEntry.target = computeTarget(lastEntry);
                pendingDelayedBranch = lastEntry;
            } else {
                resolveControl(lastEntry, pc);
            }
        }

        TraceEntry entry = new TraceEntry(entries.size() + 1, pc, statement,
                statement.getSourceLine(), inDelaySlot);
        entries.add(entry);
        lastEntry = entry;
    }

    private void resolveControl(TraceEntry entry, int nextPc) {
        if (!isControlTransfer(entry.statement)) {
            return;
        }
        Integer possibleTarget = entry.target == null ? computeTarget(entry) : entry.target;
        entry.target = possibleTarget;
        if (possibleTarget == null) {
            entry.taken = Boolean.FALSE;
        } else {
            entry.taken = Boolean.valueOf(nextPc == possibleTarget.intValue());
        }
    }

    private Integer computeTarget(TraceEntry entry) {
        BasicInstruction instruction = (BasicInstruction) entry.statement.getInstruction();
        String name = instruction.getName().toLowerCase();
        int[] operands = entry.statement.getOperands();
        if (operands == null) {
            return null;
        }
        if (name.equals("j") || name.equals("jal")) {
            if (operands.length == 0) {
                return null;
            }
            return Integer.valueOf(((entry.pc + 4) & 0xf0000000) | (operands[0] << 2));
        }
        if (name.equals("jr") || name.equals("jalr")) {
            int source = name.equals("jalr") && operands.length > 1 ? operands[1] : operands[0];
            if (source >= 0 && source < RegisterFile.getRegisters().length) {
                return Integer.valueOf(RegisterFile.getRegisters()[source].getValueNoNotify());
            }
            return null;
        }
        if (InstructionInfo.analyze(entry.statement).isBranch) {
            int count = operandCount(instruction);
            if (count == 0) {
                return null;
            }
            return Integer.valueOf(entry.pc + 4 + (operands[count - 1] << 2));
        }
        return null;
    }

    private int operandCount(BasicInstruction instruction) {
        int count = 0;
        mars.assembler.TokenList tokens = instruction.getTokenList();
        for (int i = 1; i < tokens.size(); i++) {
            mars.assembler.Token token = tokens.get(i);
            if (token.getType() != mars.assembler.TokenTypes.LEFT_PAREN
                    && token.getType() != mars.assembler.TokenTypes.RIGHT_PAREN) {
                count++;
            }
        }
        return count;
    }

    private boolean isControlTransfer(ProgramStatement statement) {
        InstructionInfo info = InstructionInfo.analyze(statement);
        return info.isBranch || info.isJump;
    }

    private void finishControlInference() {
        if (pendingDelayedBranch != null) {
            if (lastEntry != null && lastEntry.isDelaySlot) {
                pendingDelayedBranch.target = computeTarget(pendingDelayedBranch);
                pendingDelayedBranch.taken = Boolean.TRUE;
            }
            pendingDelayedBranch = null;
        }
        if (lastEntry != null && isControlTransfer(lastEntry.statement) && lastEntry.taken == null) {
            lastEntry.target = computeTarget(lastEntry);
            lastEntry.taken = Boolean.valueOf(lastEntry.statement.getInstruction().getName().equalsIgnoreCase("j")
                    || lastEntry.statement.getInstruction().getName().equalsIgnoreCase("jal")
                    || lastEntry.statement.getInstruction().getName().equalsIgnoreCase("jr")
                    || lastEntry.statement.getInstruction().getName().equalsIgnoreCase("jalr"));
        }
    }

    /**
     * Puts MARS back in the state it was in just after a successful assembly. Recording leaves the
     * global memory and registers cleared, so without this a later Run/Step of the same program
     * would execute nothing and still report success. Mirrors what MARS's own Reset action does:
     * re-assemble (which rebuilds text and data segments) and reset the register files.
     */
    public static void restoreAssembledState(mars.MIPSprogram program, java.util.ArrayList programsToAssemble,
                                             boolean extendedAssemblerEnabled, boolean warningsAreErrors)
            throws ProcessingException {
        program.assemble(programsToAssemble, extendedAssemblerEnabled, warningsAreErrors);
        RegisterFile.resetRegisters();
        Coprocessor1.resetRegisters();
        Coprocessor0.resetRegisters();
    }

    private void resetSimulatorState() {
        Memory.getInstance().clear();
        RegisterFile.resetRegisters();
        Coprocessor0.resetRegisters();
        Coprocessor1.resetRegisters();
    }

    public static final class TraceResult {
        public final List<TraceEntry> entries;
        public final boolean truncated;
        public final ProcessingException exception;
        public final boolean completed;
        /** True when MARS delayed branching was on: the instruction after every branch/jump is a delay slot. */
        public final boolean delayedBranching;

        /**
         * Why this trace does not describe a complete run, or {@code null} if the program ran to
         * its end. A student-facing sentence: a crash reports MARS's own error text, a truncated
         * trace says how many instructions were recorded.
         */
        public String incompleteReason() {
            if (exception != null) {
                String report = null;
                try { report = exception.errors() == null ? null : exception.errors().generateErrorReport(); }
                catch (RuntimeException ignored) { }
                if (report == null || report.trim().isEmpty()) report = exception.getMessage();
                if (report == null || report.trim().isEmpty()) report = exception.toString();
                return "The program stopped with an error: " + report.trim();
            }
            if (truncated)
                return "Stopped after " + entries.size() + " instructions (instruction cap reached). The program"
                        + " did not finish, so these results describe only its first " + entries.size() + " instructions.";
            if (!completed)
                return "The program stopped before finishing (for example, it was waiting for input). These results"
                        + " describe only the " + entries.size() + " instructions that ran.";
            return null;
        }

        private TraceResult(List<TraceEntry> entries, boolean truncated,
                            ProcessingException exception, boolean completed, boolean delayedBranching) {
            this.delayedBranching = delayedBranching;
            this.entries = Collections.unmodifiableList(new ArrayList<TraceEntry>(entries));
            this.truncated = truncated;
            this.exception = exception;
            this.completed = completed;
        }

        /** Creates a completed synthetic trace for headless pipeline-model tests. */
        public static TraceResult synthetic(List<TraceEntry> entries) {
            boolean delayed = false;
            for (TraceEntry e : entries) delayed |= e.isDelaySlot;
            return new TraceResult(entries, false, null, true, delayed);
        }
    }

    public static final class TraceEntry {
        public final long sequence;
        public final int pc;
        public final ProgramStatement statement;
        public final int sourceLine;
        public final boolean isDelaySlot;
        private Boolean taken;
        private Integer target;
        private Integer effectiveMemoryAddress;

        private TraceEntry(long sequence, int pc, ProgramStatement statement,
                           int sourceLine, boolean isDelaySlot) {
            this.sequence = sequence;
            this.pc = pc;
            this.statement = statement;
            this.sourceLine = sourceLine;
            this.isDelaySlot = isDelaySlot;
        }

        /** Creates a trace entry without executing it; intended for model tests. */
        public static TraceEntry synthetic(long sequence, int pc, ProgramStatement statement,
                                           boolean isDelaySlot, Boolean taken, Integer target) {
            TraceEntry entry = new TraceEntry(sequence, pc, statement,
                    statement == null ? 0 : statement.getSourceLine(), isDelaySlot);
            entry.taken = taken;
            entry.target = target;
            return entry;
        }

        public Boolean isTaken() {
            return taken;
        }

        public Integer target() {
            return target;
        }

        public Integer effectiveMemoryAddress() {
            return effectiveMemoryAddress;
        }
    }
}
