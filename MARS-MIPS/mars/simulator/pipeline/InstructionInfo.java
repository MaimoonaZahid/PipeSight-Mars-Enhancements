package mars.simulator.pipeline;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import mars.ProgramStatement;
import mars.assembler.Token;
import mars.assembler.TokenList;
import mars.assembler.TokenTypes;
import mars.mips.instructions.BasicInstruction;
import mars.mips.instructions.Instruction;

/**
 * Pipeline register-read/write semantics for one MARS instruction.
 *
 * <p>Operand positions are interpreted from the instruction definition's
 * token list.  The explicit mnemonic classification supplies the semantic role
 * (read, write, memory address, and so on); immediate, identifier, and
 * punctuation tokens are never registers.  CP0 and CP1 are supported using
 * separate id ranges: FPRs are 64..95 and CP0 registers are 96..127.</p>
 *
 * <p>Syscall: from the static instruction alone the selected service is unknown, so
 * {@link #analyze(ProgramStatement)} models it conservatively as reading $v0 and $a0-$a3 and writing $v0.
 * When the service number captured at fetch time is available, {@link #analyze(DynamicTraceRecorder.TraceEntry)}
 * returns the exact registers that service reads and writes (see {@link SyscallRegisters}), including
 * results in $a0/$a1 and $f0.</p>
 *
 * <p>Floating point: double-precision operations (<code>.d</code> arithmetic, compares,
 * conversions to/from double, <code>ldc1</code>/<code>sdc1</code>) occupy an even/odd
 * register pair, so both halves are recorded. Each of the eight MIPS condition flags is its own
 * pseudo-register ({@link #fcc(int)}); flag 0 is {@link #FCC}, used by the forms that name no flag.</p>
 */
public final class InstructionInfo {
    public static final int ZERO = 0;
    public static final int HI = 32;
    public static final int LO = 33;
    /** Pseudo-register for coprocessor-1 condition flag 0 (the flag used when an instruction names none). */
    public static final int FCC = 34;
    /** Number of coprocessor-1 condition flags; flag n is pseudo-register {@code FCC + n} (ids 34..41). */
    public static final int FCC_FLAGS = 8;

    /** Pseudo-register id of condition flag {@code flag} (0..7). */
    public static int fcc(int flag) { return FCC + Math.max(0, Math.min(FCC_FLAGS - 1, flag)); }
    public static final int FPR_BASE = 64;
    public static final int CP0_BASE = 96;

    public final RegSet reads;
    public final RegSet writes;
    public final boolean isLoad;
    public final boolean isStore;
    public final boolean isBranch;
    public final boolean isJump;
    public final boolean isJumpAndLink;
    public final boolean isNop;
    public final boolean isSyscall;
    /** Lower-case mnemonic of the instruction ("" if unknown); used to look up execute latency. */
    public final String mnemonic;
    public final boolean readsMemory;
    public final boolean writesMemory;
    public final int storeDataRegister;
    public final int addressBaseRegister;

    private InstructionInfo(RegSet reads, RegSet writes, Classification classification,
                            int storeDataRegister, int addressBaseRegister, String mnemonic) {
        this.mnemonic = mnemonic == null ? "" : mnemonic;
        this.isSyscall = classification.kind == Kind.SYSCALL;
        this.reads = reads;
        this.writes = writes;
        this.isLoad = classification.load;
        this.isStore = classification.store;
        this.isBranch = classification.branch;
        this.isJump = classification.jump;
        this.isJumpAndLink = classification.link;
        this.isNop = classification.kind == Kind.NOP;
        this.readsMemory = classification.load || classification.store;
        this.writesMemory = classification.store;
        this.storeDataRegister = storeDataRegister;
        this.addressBaseRegister = addressBaseRegister;
    }

    public static InstructionInfo analyze(ProgramStatement statement) {
        if (statement == null || statement.getInstruction() == null) {
            return empty();
        }
        Instruction instruction = statement.getInstruction();
        Classification classification = classificationFor(instruction.getName());
        if (classification == null) {
            return conservative(statement);
        }

        RegSet reads = new RegSet();
        RegSet writes = new RegSet();
        int data = -1;
        int base = -1;
        switch (classification.kind) {
            case NOP:
                break;
            case SYSCALL:
                reads = addGpr(reads, 2);
                reads = addGpr(reads, 4);
                reads = addGpr(reads, 5);
                reads = addGpr(reads, 6);
                reads = addGpr(reads, 7);
                writes = addGpr(writes, 2);
                break;
            case JUMP:
                break;
            case JUMP_REGISTER:
                reads = addOperand(reads, statement, instruction, 0, false);
                break;
            case JUMP_LINK:
                writes = addGpr(writes, 31);
                break;
            case JUMP_LINK_REGISTER:
                if (registerOperandCount(instruction) == 1) {
                    reads = addOperand(reads, statement, instruction, 0, false);
                    writes = addGpr(writes, 31);
                } else {
                    writes = addOperand(writes, statement, instruction, 0, true);
                    reads = addOperand(reads, statement, instruction, 1, false);
                }
                break;
            case BRANCH:
                reads = addRegisterOperands(reads, statement, instruction);
                if (FLAG_READERS.contains(instruction.getName().toLowerCase()))
                    reads = addGpr(reads, fcc(flagOperand(statement, instruction, 2, 0)));   // bc1t/bc1f [flag,] label
                break;
            case BRANCH_LINK:
                reads = addRegisterOperands(reads, statement, instruction);
                writes = addGpr(writes, 31);
                break;
            case LOAD:
                writes = addOperand(writes, statement, instruction, 0, true);
                reads = addOperand(reads, statement, instruction, 2, false);
                break;
            case LOAD_LEFT_RIGHT:
                writes = addOperand(writes, statement, instruction, 0, true);
                reads = addOperand(reads, statement, instruction, 0, false);
                reads = addOperand(reads, statement, instruction, 2, false);
                break;
            case STORE:
                reads = addOperand(reads, statement, instruction, 0, false);
                reads = addOperand(reads, statement, instruction, 2, false);
                data = operandRegister(statement, instruction, 0);
                base = operandRegister(statement, instruction, 2);
                break;
            case STORE_CONDITIONAL:
                reads = addOperand(reads, statement, instruction, 0, false);
                reads = addOperand(reads, statement, instruction, 2, false);
                writes = addOperand(writes, statement, instruction, 0, true);
                data = operandRegister(statement, instruction, 0);
                base = operandRegister(statement, instruction, 2);
                break;
            case HI_LO_WRITE:
                reads = addOperand(reads, statement, instruction, 0, false);
                writes = addGpr(writes, classification.hiLoRegister);
                break;
            case HI_LO_READ:
                reads = addGpr(reads, classification.hiLoRegister);
                writes = addOperand(writes, statement, instruction, 0, true);
                break;
            case HI_LO_MULTIPLY:
                reads = addOperand(reads, statement, instruction, 0, false);
                reads = addOperand(reads, statement, instruction, 1, false);
                if (ACCUMULATING.contains(instruction.getName().toLowerCase())) {
                    // madd/maddu/msub/msubu add to or subtract from the existing HI:LO.
                    reads = addGpr(reads, HI);
                    reads = addGpr(reads, LO);
                }
                writes = addGpr(writes, HI);
                writes = addGpr(writes, LO);
                break;
            case FP_COMPARE:
                reads = addRegisterOperands(reads, statement, instruction);
                writes = addGpr(writes, fcc(flagOperand(statement, instruction, 3, 0)));  // c.cond.fmt [flag,] fs, ft
                break;
            case ALU_DEST_SOURCE:
                writes = addOperand(writes, statement, instruction, 0, true);
                reads = addRegisterOperands(reads, statement, instruction, 1);
                break;
            case ALU_DEST_SOURCES:
                writes = addOperand(writes, statement, instruction, 0, true);
                reads = addRegisterOperands(reads, statement, instruction, 1);
                break;
            case READ_SOURCES:
                reads = addRegisterOperands(reads, statement, instruction);
                break;
            case COP0_FROM:
                writes = addOperand(writes, statement, instruction, 0, true);
                reads = addSpecificOperand(reads, statement, 1, CP0_BASE);
                break;
            case COP0_TO:
                reads = addOperand(reads, statement, instruction, 0, false);
                writes = addSpecificOperand(writes, statement, 1, CP0_BASE);
                break;
            case COP1_FROM:
                writes = addOperand(writes, statement, instruction, 0, true);
                reads = addSpecificOperand(reads, statement, 1, FPR_BASE);
                break;
            case COP1_TO:
                reads = addOperand(reads, statement, instruction, 0, false);
                writes = addSpecificOperand(writes, statement, 1, FPR_BASE);
                break;
            case NONE:
                break;
            default:
                reads = addRegisterOperands(reads, statement, instruction);
                break;
        }
        String name = instruction.getName().toLowerCase();
        if (classification.kind != Kind.BRANCH && FLAG_READERS.contains(name)) {
            reads = addGpr(reads, fcc(flagOperand(statement, instruction, 3, 2)));   // movf/movt (.s/.d) rd, rs [, flag]
        }
        reads = widen(reads, DOUBLE_SOURCES.contains(name));
        writes = widen(writes, DOUBLE_DESTINATIONS.contains(name));
        return new InstructionInfo(reads, writes, classification, data, base, name);
    }

    /**
     * Like {@link #analyze(ProgramStatement)} but uses what the recorder captured while the instruction
     * executed. Today that refines {@code syscall}: with the service number known, only the registers that
     * service actually reads and writes are reported.
     */
    public static InstructionInfo analyze(DynamicTraceRecorder.TraceEntry entry) {
        InstructionInfo base = analyze(entry.statement);
        Integer service = entry.syscallService();
        if (!base.isSyscall || service == null) return base;
        int[][] registers = SyscallRegisters.lookup(service.intValue());
        if (registers == null) return base;
        RegSet reads = addGpr(new RegSet(), 2);               // every service reads $v0
        for (int register : registers[0]) reads = addGpr(reads, register);
        RegSet writes = new RegSet();
        for (int register : registers[1]) writes = addGpr(writes, register);
        return new InstructionInfo(reads, writes, classificationFor("syscall"), -1, -1, base.mnemonic);
    }

    /** A double occupies FPR n and n+1; add the odd partner of every even FPR in the set. */
    private static RegSet widen(RegSet set, boolean isDouble) {
        if (!isDouble) {
            return set;
        }
        RegSet result = set;
        for (int register = FPR_BASE; register < FPR_BASE + 32; register += 2) {
            if (set.contains(register)) {
                result = result.add(register + 1);
            }
        }
        return result;
    }

    public static boolean hasExplicitClassification(BasicInstruction instruction) {
        return instruction != null && classificationFor(instruction.getName()) != null;
    }

    static Classification classificationFor(String mnemonic) {
        return CLASSIFICATIONS.get(mnemonic.toLowerCase());
    }

    private static InstructionInfo empty() {
        return new InstructionInfo(new RegSet(), new RegSet(), Classification.NONE, -1, -1, "");
    }

    private static InstructionInfo conservative(ProgramStatement statement) {
        Instruction instruction = statement.getInstruction();
        RegSet reads = addRegisterOperands(new RegSet(), statement, instruction);
        return new InstructionInfo(reads, new RegSet(), Classification.NONE, -1, -1,
                instruction.getName().toLowerCase());
    }

    private static RegSet addGpr(RegSet set, int register) {
        return register == ZERO ? set : set.add(register);
    }

    private static RegSet addOperand(RegSet set, ProgramStatement statement,
                                     Instruction instruction, int operand, boolean write) {
        int register = operandRegister(statement, instruction, operand);
        if (register < 0) {
            return set;
        }
        return register < 32 ? addGpr(set, register) : set.add(register);
    }

    private static RegSet addSpecificOperand(RegSet set, ProgramStatement statement,
                                             int operand, int base) {
        int[] operands = statement.getOperands();
        if (operands == null || operand >= operands.length) {
            return set;
        }
        return operands[operand] == ZERO && base == 0 ? set : set.add(base + operands[operand]);
    }

    private static RegSet addRegisterOperands(RegSet set, ProgramStatement statement,
                                              Instruction instruction) {
        return addRegisterOperands(set, statement, instruction, 0);
    }

    private static RegSet addRegisterOperands(RegSet set, ProgramStatement statement,
                                              Instruction instruction, int firstOperand) {
        TokenList tokens = instruction.getTokenList();
        int operand = 0;
        for (int i = 1; i < tokens.size(); i++) {
            Token token = tokens.get(i);
            if (token.getType() == TokenTypes.LEFT_PAREN || token.getType() == TokenTypes.RIGHT_PAREN) {
                continue;
            }
            if (operand >= firstOperand && isRegisterToken(token.getType())) {
                set = addOperand(set, statement, instruction, operand, false);
            }
            operand++;
        }
        return set;
    }

    /**
     * The condition flag an FP instruction names, or 0 when it uses the short form. {@code operandsWithFlag}
     * is the operand count of the long form (punctuation excluded) and {@code flagIndex} where the flag sits.
     */
    private static int flagOperand(ProgramStatement statement, Instruction instruction,
                                   int operandsWithFlag, int flagIndex) {
        int count = 0;
        TokenList tokens = instruction.getTokenList();
        for (int i = 1; i < tokens.size(); i++) {
            TokenTypes type = tokens.get(i).getType();
            if (type != TokenTypes.LEFT_PAREN && type != TokenTypes.RIGHT_PAREN) count++;
        }
        int[] values = statement.getOperands();
        if (count != operandsWithFlag || values == null || flagIndex >= values.length) return 0;
        return values[flagIndex];
    }

    private static int registerOperandCount(Instruction instruction) {
        int count = 0;
        TokenList tokens = instruction.getTokenList();
        for (int i = 1; i < tokens.size(); i++) {
            if (isRegisterToken(tokens.get(i).getType())) {
                count++;
            }
        }
        return count;
    }

    private static int operandRegister(ProgramStatement statement, Instruction instruction, int operand) {
        Token token = operandToken(instruction, operand);
        int[] values = statement.getOperands();
        if (token == null || values == null || operand >= values.length || !isRegisterToken(token.getType())) {
            return -1;
        }
        if (token.getType() == TokenTypes.FP_REGISTER_NAME) {
            return FPR_BASE + values[operand];
        }
        return values[operand];
    }

    private static Token operandToken(Instruction instruction, int operand) {
        TokenList tokens = instruction.getTokenList();
        int current = 0;
        for (int i = 1; i < tokens.size(); i++) {
            Token token = tokens.get(i);
            if (token.getType() == TokenTypes.LEFT_PAREN || token.getType() == TokenTypes.RIGHT_PAREN) {
                continue;
            }
            if (current++ == operand) {
                return token;
            }
        }
        return null;
    }

    private static boolean isRegisterToken(TokenTypes type) {
        return type == TokenTypes.REGISTER_NAME || type == TokenTypes.REGISTER_NUMBER
                || type == TokenTypes.FP_REGISTER_NAME;
    }

    private enum Kind {
        NONE, NOP, ALU_DEST_SOURCE, ALU_DEST_SOURCES, READ_SOURCES, LOAD, LOAD_LEFT_RIGHT,
        STORE, STORE_CONDITIONAL, BRANCH, BRANCH_LINK, JUMP, JUMP_REGISTER,
        JUMP_LINK, JUMP_LINK_REGISTER, HI_LO_WRITE, HI_LO_READ, HI_LO_MULTIPLY,
        COP0_FROM, COP0_TO, COP1_FROM, COP1_TO, SYSCALL, FP_COMPARE
    }

    static final class Classification {
        static final Classification NONE = new Classification(Kind.NONE, false, false, false, false, false, -1);
        final Kind kind;
        final boolean load;
        final boolean store;
        final boolean branch;
        final boolean jump;
        final boolean link;
        final int hiLoRegister;

        Classification(Kind kind, boolean load, boolean store, boolean branch,
                       boolean jump, boolean link, int hiLoRegister) {
            this.kind = kind;
            this.load = load;
            this.store = store;
            this.branch = branch;
            this.jump = jump;
            this.link = link;
            this.hiLoRegister = hiLoRegister;
        }
    }

    private static Classification c(Kind kind) {
        return new Classification(kind, false, false, false, false, false, -1);
    }

    private static Classification load() {
        return new Classification(Kind.LOAD, true, false, false, false, false, -1);
    }

    private static Classification store(Kind kind) {
        return new Classification(kind, false, true, false, false, false, -1);
    }

    private static Classification branch(boolean link) {
        return new Classification(link ? Kind.BRANCH_LINK : Kind.BRANCH, false, false, true, false, link, -1);
    }

    private static Classification jump(boolean link) {
        return new Classification(link ? Kind.JUMP_LINK : Kind.JUMP, false, false, false, true, link, -1);
    }

    private static Classification jumpRegister(boolean link) {
        return new Classification(link ? Kind.JUMP_LINK_REGISTER : Kind.JUMP_REGISTER,
                false, false, false, true, link, -1);
    }

    private static Classification hiLo(Kind kind, int register) {
        return new Classification(kind, false, false, false, false, false, register);
    }

    private static Map<String, Classification> buildClassifications() {
        Map<String, Classification> map = new HashMap<String, Classification>();
        put(map, c(Kind.NOP), "nop");
        put(map, c(Kind.SYSCALL), "syscall");
        put(map, jump(false), "j");
        put(map, jump(true), "jal");
        put(map, jumpRegister(false), "jr");
        put(map, jumpRegister(true), "jalr");
        put(map, branch(false), "beq", "bne", "bgez", "bgtz", "blez", "bltz", "bc1f", "bc1t");
        put(map, branch(true), "bgezal", "bltzal");
        put(map, load(), "lw", "ll", "lb", "lh", "lhu", "lbu", "lwl", "lwr", "lwc1", "ldc1");
        map.put("lwl", new Classification(Kind.LOAD_LEFT_RIGHT, true, false, false, false, false, -1));
        map.put("lwr", new Classification(Kind.LOAD_LEFT_RIGHT, true, false, false, false, false, -1));
        put(map, store(Kind.STORE), "sw", "sb", "sh", "swl", "swr", "swc1", "sdc1");
        put(map, store(Kind.STORE_CONDITIONAL), "sc");
        put(map, hiLo(Kind.HI_LO_MULTIPLY, -1), "mult", "multu", "div", "divu", "madd", "maddu", "msub", "msubu");
        put(map, hiLo(Kind.HI_LO_READ, HI), "mfhi");
        put(map, hiLo(Kind.HI_LO_READ, LO), "mflo");
        put(map, hiLo(Kind.HI_LO_WRITE, HI), "mthi");
        put(map, hiLo(Kind.HI_LO_WRITE, LO), "mtlo");
        put(map, c(Kind.COP0_FROM), "mfc0");
        put(map, c(Kind.COP0_TO), "mtc0");
        put(map, c(Kind.COP1_FROM), "mfc1");
        put(map, c(Kind.COP1_TO), "mtc1");
        put(map, c(Kind.ALU_DEST_SOURCE), "clo", "clz", "lui", "movf", "movt", "mov.d", "mov.s", "abs.d", "abs.s", "neg.d", "neg.s", "sqrt.d", "sqrt.s", "floor.w.d", "floor.w.s", "ceil.w.d", "ceil.w.s", "round.w.d", "round.w.s", "trunc.w.d", "trunc.w.s", "cvt.d.s", "cvt.d.w", "cvt.s.d", "cvt.s.w", "cvt.w.d", "cvt.w.s");
        put(map, c(Kind.ALU_DEST_SOURCES), "add", "sub", "addu", "subu", "and", "or", "nor", "xor", "mul", "sll", "sllv", "srl", "srlv", "sra", "srav", "slt", "sltu", "addi", "addiu", "andi", "ori", "xori", "slti", "sltiu", "movn", "movz", "add.d", "add.s", "sub.d", "sub.s", "mul.d", "mul.s", "div.d", "div.s", "movf.d", "movf.s", "movt.d", "movt.s", "movn.d", "movn.s", "movz.d", "movz.s");
        put(map, c(Kind.READ_SOURCES), "teq", "tge", "tgeu", "tlt", "tltu", "tne", "teqi", "tgei", "tgeiu", "tlti", "tltiu", "tnei");
        put(map, c(Kind.NONE), "break", "eret");
        put(map, c(Kind.FP_COMPARE), "c.eq.d", "c.eq.s", "c.le.d", "c.le.s", "c.lt.d", "c.lt.s");
        return Collections.unmodifiableMap(map);
    }

    private static void put(Map<String, Classification> map, Classification classification, String... names) {
        for (String name : names) {
            map.put(name, classification);
        }
    }

    private static final Map<String, Classification> CLASSIFICATIONS = buildClassifications();

    private static final java.util.Set<String> ACCUMULATING = names("madd", "maddu", "msub", "msubu");
    private static final java.util.Set<String> FLAG_READERS = names("bc1t", "bc1f", "movf", "movt",
            "movf.s", "movt.s", "movf.d", "movt.d");
    /** Mnemonics whose FP source operands are doubles (even/odd pairs). */
    private static final java.util.Set<String> DOUBLE_SOURCES = names(
            "add.d", "sub.d", "mul.d", "div.d", "sqrt.d", "abs.d", "neg.d", "mov.d",
            "movf.d", "movt.d", "movn.d", "movz.d", "c.eq.d", "c.le.d", "c.lt.d",
            "cvt.s.d", "cvt.w.d", "floor.w.d", "ceil.w.d", "round.w.d", "trunc.w.d", "sdc1");
    /** Mnemonics whose FP destination operand is a double (even/odd pair). */
    private static final java.util.Set<String> DOUBLE_DESTINATIONS = names(
            "add.d", "sub.d", "mul.d", "div.d", "sqrt.d", "abs.d", "neg.d", "mov.d",
            "movf.d", "movt.d", "movn.d", "movz.d", "cvt.d.s", "cvt.d.w", "ldc1");

    private static java.util.Set<String> names(String... values) {
        return Collections.unmodifiableSet(new java.util.HashSet<String>(java.util.Arrays.asList(values)));
    }
}
