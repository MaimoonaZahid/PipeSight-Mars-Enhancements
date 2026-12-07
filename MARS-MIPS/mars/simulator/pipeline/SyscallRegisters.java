package mars.simulator.pipeline;

import java.util.HashMap;
import java.util.Map;

/**
 * Which registers each MARS syscall service really reads and writes, so a {@code syscall} does not have to
 * be modelled conservatively once the service number ($v0 at fetch time) is known.
 *
 * <p>Every service reads $v0 (the service number). Arguments and results below follow the behaviour of the
 * classes in {@code mars.mips.instructions.syscalls}. Registers are pipeline ids: 0..31 are GPRs and
 * {@link InstructionInfo#FPR_BASE}+n is $f<i>n</i>. A service not in this table returns {@code null} and is
 * modelled conservatively by the caller.</p>
 */
final class SyscallRegisters {
    private static final int F = InstructionInfo.FPR_BASE;
    private static final int V0 = 2, A0 = 4, A1 = 5, A2 = 6, A3 = 7;
    private static final Map<Integer, int[][]> TABLE = new HashMap<Integer, int[][]>();

    private static void s(int service, int[] reads, int[] writes) { TABLE.put(service, new int[][] { reads, writes }); }
    private static int[] r(int... regs) { return regs; }

    static {
        s(1,  r(A0), r());                  // print int
        s(2,  r(F + 12), r());              // print float
        s(3,  r(F + 12, F + 13), r());      // print double
        s(4,  r(A0), r());                  // print string
        s(5,  r(), r(V0));                  // read int
        s(6,  r(), r(F));                   // read float -> $f0
        s(7,  r(), r(F, F + 1));            // read double -> $f0/$f1
        s(8,  r(A0, A1), r());              // read string
        s(9,  r(A0), r(V0));                // sbrk
        s(10, r(), r());                    // exit
        s(11, r(A0), r());                  // print char
        s(12, r(), r(V0));                  // read char
        s(13, r(A0, A1, A2), r(V0));        // open
        s(14, r(A0, A1, A2), r(V0));        // read
        s(15, r(A0, A1, A2), r(V0));        // write
        s(16, r(A0), r());                  // close
        s(17, r(A0), r());                  // exit2
        s(30, r(), r(A0, A1));              // time -> $a0/$a1
        s(31, r(A0, A1, A2, A3), r());      // midi out
        s(32, r(A0), r());                  // sleep
        s(33, r(A0, A1, A2, A3), r());      // midi out sync
        s(34, r(A0), r());                  // print int hex
        s(35, r(A0), r());                  // print int binary
        s(36, r(A0), r());                  // print int unsigned
        s(40, r(A0, A1), r());              // random seed
        s(41, r(A0), r(A0));                // random int
        s(42, r(A0, A1), r(A0));            // random int range
        s(43, r(A0), r(F));                 // random float -> $f0
        s(44, r(A0), r(F, F + 1));          // random double -> $f0/$f1
        s(50, r(A0), r(A0));                // confirm dialog
        s(51, r(A0), r(A0, A1));            // input dialog int
        s(52, r(A0), r(F, A1));             // input dialog float
        s(53, r(A0), r(F, F + 1, A1));      // input dialog double
        s(54, r(A0, A1, A2), r(A1));        // input dialog string
        s(55, r(A0, A1), r());              // message dialog
        s(56, r(A0, A1), r());              // message dialog int
        s(57, r(A0, F + 12), r());          // message dialog float
        s(58, r(A0, F + 12, F + 13), r());  // message dialog double
        s(59, r(A0, A1), r());              // message dialog string
    }

    private SyscallRegisters() { }

    /** {@code {reads, writes}} for the service, or null if unknown. $v0 is added by the caller. */
    static int[][] lookup(int service) { return TABLE.get(Integer.valueOf(service)); }
}
