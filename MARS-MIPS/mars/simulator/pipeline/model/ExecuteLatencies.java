package mars.simulator.pipeline.model;

import java.util.Arrays;

/**
 * Execute-stage latencies for operations that are not single-cycle in real hardware.
 *
 * <p>A latency of {@code n} means the operation needs {@code n} cycles. Two ways to model that:</p>
 * <ul>
 *   <li><b>Blocking</b> (default): the instruction occupies EX for {@code n} cycles and the whole pipeline is
 *       held (the simple textbook "multi-cycle EX" design).</li>
 *   <li><b>Overlapped</b>: multiply/divide and FP operations run in separate functional units. The pipeline keeps
 *       flowing; only an instruction that needs the late result (RAW), writes the same register before the
 *       earlier writer finishes (WAW), or needs a busy non-pipelined unit waits. By default FP add/sub and
 *       multiply are fully pipelined and integer multiply/divide and FP divide/sqrt are not; both that and the
 *       number of units are configurable with {@link #withUnit}.</li>
 * </ul>
 *
 * <p>Further options: {@code syscall} latency models the cost of the system call/I-O (it always holds the
 * pipeline); {@code syscallTrap} makes each syscall flush the pipeline like a trap into the operating system;
 * {@code earlyOut} makes integer multiply/divide latency depend on the operand values (small operands finish
 * sooner, up to the configured latency, which is then the worst case).</p>
 *
 * <p>{@code unit()} (every latency 1) reproduces the classic single-cycle-EX pipeline exactly.</p>
 */
public final class ExecuteLatencies {
    /** Functional units used in overlapped mode. NONE = ordinary single-cycle ALU path. */
    public enum Unit { NONE, INT_MULDIV, FP_ADD, FP_MUL, FP_DIVSQRT }

    public final int intMultiply;   // mult, multu, madd, maddu, msub, msubu, mul
    public final int intDivide;     // div, divu
    public final int fpAddSub;      // add.s/d, sub.s/d
    public final int fpMultiply;    // mul.s/d
    public final int fpDivide;      // div.s/d
    public final int fpSqrt;        // sqrt.s/d
    /** Cycles a syscall holds the pipeline (1 = no extra cost). */
    public final int syscall;
    /** True when multi-cycle operations run in overlapped functional units instead of holding the pipeline. */
    public final boolean overlapped;
    /** True when each syscall flushes younger instructions like a trap (charged as an exception). */
    public final boolean syscallTrap;
    /** True when integer multiply/divide latency depends on the operand values. */
    public final boolean earlyOut;
    private final int[] unitCount;            // per Unit ordinal, >= 1
    private final boolean[] unitPipelined;    // per Unit ordinal

    private static final ExecuteLatencies UNIT = new ExecuteLatencies(1, 1, 1, 1, 1, 1);
    private static final ExecuteLatencies TEXTBOOK = new ExecuteLatencies(4, 10, 2, 4, 12, 12);
    private static final ExecuteLatencies TEXTBOOK_OVERLAPPED = new ExecuteLatencies(4, 10, 2, 4, 12, 12, 1, true);

    public ExecuteLatencies(int intMultiply, int intDivide, int fpAddSub, int fpMultiply, int fpDivide, int fpSqrt) {
        this(intMultiply, intDivide, fpAddSub, fpMultiply, fpDivide, fpSqrt, 1, false);
    }

    public ExecuteLatencies(int intMultiply, int intDivide, int fpAddSub, int fpMultiply, int fpDivide, int fpSqrt,
                            int syscall, boolean overlapped) {
        this(intMultiply, intDivide, fpAddSub, fpMultiply, fpDivide, fpSqrt, syscall, overlapped, false, false,
                defaultCounts(), defaultPipelined());
    }

    private ExecuteLatencies(int intMultiply, int intDivide, int fpAddSub, int fpMultiply, int fpDivide, int fpSqrt,
                             int syscall, boolean overlapped, boolean syscallTrap, boolean earlyOut,
                             int[] unitCount, boolean[] unitPipelined) {
        this.intMultiply = check(intMultiply); this.intDivide = check(intDivide);
        this.fpAddSub = check(fpAddSub); this.fpMultiply = check(fpMultiply);
        this.fpDivide = check(fpDivide); this.fpSqrt = check(fpSqrt);
        this.syscall = check(syscall); this.overlapped = overlapped;
        this.syscallTrap = syscallTrap; this.earlyOut = earlyOut;
        this.unitCount = unitCount; this.unitPipelined = unitPipelined;
    }

    private static int[] defaultCounts() { int[] c = new int[Unit.values().length]; Arrays.fill(c, 1); return c; }

    private static boolean[] defaultPipelined() {
        boolean[] p = new boolean[Unit.values().length];
        p[Unit.FP_ADD.ordinal()] = true;
        p[Unit.FP_MUL.ordinal()] = true;
        return p;
    }

    private static int check(int value) {
        if (value < 1) throw new IllegalArgumentException("execute latency must be at least 1");
        return value;
    }

    private ExecuteLatencies copy(int syscall, boolean overlapped, boolean syscallTrap, boolean earlyOut,
                                  int[] counts, boolean[] pipelined) {
        return new ExecuteLatencies(intMultiply, intDivide, fpAddSub, fpMultiply, fpDivide, fpSqrt, syscall,
                overlapped, syscallTrap, earlyOut, counts, pipelined);
    }

    /** Every operation takes one EX cycle (the default). */
    public static ExecuteLatencies unit() { return UNIT; }

    /** Representative teaching numbers, blocking: mul 4, div 10, FP add 2, FP mul 4, FP div/sqrt 12. */
    public static ExecuteLatencies textbook() { return TEXTBOOK; }

    /** The same latencies, but in overlapped functional units. */
    public static ExecuteLatencies textbookOverlapped() { return TEXTBOOK_OVERLAPPED; }

    /** A copy whose syscalls hold the pipeline for {@code cycles} cycles. */
    public ExecuteLatencies withSyscall(int cycles) {
        return copy(cycles, overlapped, syscallTrap, earlyOut, unitCount, unitPipelined);
    }

    /** A copy using overlapped (true) or blocking (false) functional units. */
    public ExecuteLatencies withOverlap(boolean overlap) {
        return copy(syscall, overlap, syscallTrap, earlyOut, unitCount, unitPipelined);
    }

    /** A copy in which every syscall also flushes the pipeline like a trap into the operating system. */
    public ExecuteLatencies withSyscallTrap(boolean trap) {
        return copy(syscall, overlapped, trap, earlyOut, unitCount, unitPipelined);
    }

    /** A copy whose integer multiply/divide latency depends on the operand values (configured latency = worst case). */
    public ExecuteLatencies withEarlyOut(boolean early) {
        return copy(syscall, overlapped, syscallTrap, early, unitCount, unitPipelined);
    }

    /**
     * A copy with {@code count} identical copies of {@code unit} (at least 1), each pipelined or not. A pipelined
     * unit accepts a new operation every cycle, so its count is irrelevant; a non-pipelined one is busy until its
     * operation finishes, and an operation only waits if every copy is busy. Only matters in overlapped mode.
     */
    public ExecuteLatencies withUnit(Unit unit, int count, boolean pipelined) {
        if (unit == Unit.NONE) throw new IllegalArgumentException("NONE is not a functional unit");
        int[] counts = unitCount.clone();
        boolean[] flags = unitPipelined.clone();
        counts[unit.ordinal()] = check(count);
        flags[unit.ordinal()] = pipelined;
        return copy(syscall, overlapped, syscallTrap, earlyOut, counts, flags);
    }

    /** Number of identical copies of the unit. */
    public int unitCount(Unit unit) { return unitCount[unit.ordinal()]; }

    /** True if the unit accepts a new operation every cycle (so it is never "busy"). */
    public boolean isPipelined(Unit unit) { return unit == Unit.NONE || unitPipelined[unit.ordinal()]; }

    public boolean isUnit() { return equals(UNIT); }

    /** EX cycles for a (lower-case) mnemonic, ignoring operand values. */
    public int cyclesFor(String mnemonic) { return cyclesFor(mnemonic, null, null); }

    /**
     * EX cycles for an instruction. {@code a} and {@code b} are the two source operands (rs, rt) when known;
     * with {@link #earlyOut} they shorten integer multiply/divide: a multiply needs one cycle plus one per
     * significant byte of the multiplier, a divide two cycles plus one per quotient bit, never more than the
     * configured worst case.
     */
    public int cyclesFor(String mnemonic, Integer a, Integer b) {
        if (mnemonic == null) return 1;
        switch (mnemonic) {
            case "mult": case "multu": case "madd": case "maddu": case "msub": case "msubu": case "mul": {
                if (!earlyOut || b == null) return intMultiply;
                long magnitude = magnitude(b.intValue(), mnemonic.endsWith("u"));
                int bytes = Math.max(1, (bitLength(magnitude) + 7) / 8);
                return Math.max(1, Math.min(intMultiply, 1 + bytes));
            }
            case "div": case "divu": {
                if (!earlyOut || a == null || b == null) return intDivide;
                boolean unsigned = mnemonic.equals("divu");
                long divisor = magnitude(b.intValue(), unsigned);
                if (divisor == 0) return Math.max(1, Math.min(intDivide, 2));
                int quotientBits = Math.max(1, bitLength(magnitude(a.intValue(), unsigned)) - bitLength(divisor) + 1);
                return Math.max(1, Math.min(intDivide, 2 + quotientBits));
            }
            case "add.s": case "add.d": case "sub.s": case "sub.d":
                return fpAddSub;
            case "mul.s": case "mul.d":
                return fpMultiply;
            case "div.s": case "div.d":
                return fpDivide;
            case "sqrt.s": case "sqrt.d":
                return fpSqrt;
            case "syscall":
                return syscall;
            default:
                return 1;
        }
    }

    private static long magnitude(int value, boolean unsigned) {
        return unsigned ? (value & 0xffffffffL) : Math.abs((long) value);
    }

    private static int bitLength(long value) { return 64 - Long.numberOfLeadingZeros(value); }

    /** True for the mnemonics whose latency can depend on operand values (so the recorder must capture them). */
    public static boolean usesOperandValues(String mnemonic) {
        if (mnemonic == null) return false;
        switch (mnemonic) {
            case "mult": case "multu": case "madd": case "maddu": case "msub": case "msubu": case "mul":
            case "div": case "divu":
                return true;
            default:
                return false;
        }
    }

    /** The functional unit an operation uses in overlapped mode (syscall and ordinary ops use NONE). */
    public static Unit unitFor(String mnemonic) {
        if (mnemonic == null) return Unit.NONE;
        switch (mnemonic) {
            case "mult": case "multu": case "madd": case "maddu": case "msub": case "msubu": case "mul":
            case "div": case "divu":
                return Unit.INT_MULDIV;
            case "add.s": case "add.d": case "sub.s": case "sub.d":
                return Unit.FP_ADD;
            case "mul.s": case "mul.d":
                return Unit.FP_MUL;
            case "div.s": case "div.d": case "sqrt.s": case "sqrt.d":
                return Unit.FP_DIVSQRT;
            default:
                return Unit.NONE;
        }
    }

    @Override public boolean equals(Object other) {
        if (!(other instanceof ExecuteLatencies)) return false;
        ExecuteLatencies o = (ExecuteLatencies) other;
        return intMultiply == o.intMultiply && intDivide == o.intDivide && fpAddSub == o.fpAddSub
                && fpMultiply == o.fpMultiply && fpDivide == o.fpDivide && fpSqrt == o.fpSqrt
                && syscall == o.syscall && overlapped == o.overlapped && syscallTrap == o.syscallTrap
                && earlyOut == o.earlyOut && Arrays.equals(unitCount, o.unitCount)
                && Arrays.equals(unitPipelined, o.unitPipelined);
    }

    @Override public int hashCode() {
        int h = ((((intMultiply * 31 + intDivide) * 31 + fpAddSub) * 31 + fpMultiply) * 31 + fpDivide) * 31 + fpSqrt;
        h = (h * 31 + syscall) * 31 + (overlapped ? 1 : 0);
        h = (h * 31 + (syscallTrap ? 1 : 0)) * 31 + (earlyOut ? 1 : 0);
        return (h * 31 + Arrays.hashCode(unitCount)) * 31 + Arrays.hashCode(unitPipelined);
    }

    @Override public String toString() {
        return "mul=" + intMultiply + " div=" + intDivide + " fpAdd=" + fpAddSub + " fpMul=" + fpMultiply
                + " fpDiv=" + fpDivide + " fpSqrt=" + fpSqrt + (syscall > 1 ? " syscall=" + syscall : "")
                + (syscallTrap ? " syscall-trap" : "") + (earlyOut ? " early-out" : "")
                + (overlapped ? " overlapped" : " blocking");
    }
}
