package mars.simulator.pipeline;

/**
 * Small immutable-value-style register set backed by two 64-bit masks.
 * Register ids 0..127 are supported.  The pipeline uses 0..31 for GPRs,
 * 32/33 for HI/LO, 64..95 for FPRs, and 96..127 for CP0 registers.
 */
public final class RegSet {
    private final long low;
    private final long high;

    public RegSet() {
        this(0L, 0L);
    }

    private RegSet(long low, long high) {
        this.low = low;
        this.high = high;
    }

    public RegSet add(int register) {
        if (register < 0 || register >= 128) {
            return this;
        }
        if (register < 64) {
            return new RegSet(low | (1L << register), high);
        }
        return new RegSet(low, high | (1L << (register - 64)));
    }

    public boolean contains(int register) {
        if (register < 0 || register >= 128) {
            return false;
        }
        return register < 64
                ? (low & (1L << register)) != 0
                : (high & (1L << (register - 64))) != 0;
    }

    public boolean isEmpty() {
        return low == 0L && high == 0L;
    }

    public int size() {
        return Long.bitCount(low) + Long.bitCount(high);
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof RegSet)) {
            return false;
        }
        RegSet that = (RegSet) other;
        return low == that.low && high == that.high;
    }

    @Override
    public int hashCode() {
        return (int) (low ^ (low >>> 32) ^ high ^ (high >>> 32));
    }

    @Override
    public String toString() {
        StringBuilder result = new StringBuilder("{");
        boolean first = true;
        for (int register = 0; register < 128; register++) {
            if (contains(register)) {
                if (!first) {
                    result.append(", ");
                }
                result.append(register);
                first = false;
            }
        }
        return result.append('}').toString();
    }
}
