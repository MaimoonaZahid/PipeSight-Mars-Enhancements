package mars.simulator.pipeline.model;

/** Functional LRU set-associative cache used to classify each access of a recorded trace as hit or miss. */
public final class CacheModel {
    /** Result codes of {@link #access(int, boolean)}. */
    public static final int HIT = 0, MISS = 1, MISS_EVICTED_DIRTY = 2;

    private final CacheConfig config;
    private final long[] tags;        // [set * ways + way]
    private final boolean[] valid;
    private final boolean[] dirty;
    private final long[] lastUse;
    private long clock;
    private int hits, misses, writebacks, prefetches;

    public CacheModel(CacheConfig config) {
        if (config == null) throw new IllegalArgumentException("config required");
        this.config = config;
        int slots = config.sets * config.ways;
        tags = new long[slots]; valid = new boolean[slots]; dirty = new boolean[slots]; lastUse = new long[slots];
    }

    /** A read access: looks the address up, filling the line on a miss. Returns true on a hit. */
    public boolean access(int address) {
        return access(address, false) == HIT;
    }

    /**
     * Looks the address up, filling the line on a miss (write-allocate; a write marks the line dirty).
     * Returns {@link #HIT}, {@link #MISS}, or {@link #MISS_EVICTED_DIRTY} when the miss displaced a modified line.
     * With next-line prefetching a miss also fills the following line, without counting as an access.
     */
    public int access(int address, boolean write) {
        return lookup(address, write, true);
    }

    /**
     * Like a read access (fills the line, updates LRU) but invisible to the hit/miss statistics. Used for
     * wrong-path fetches: they change what is in the cache but are not accesses the program made.
     */
    public void touch(int address) {
        lookup(address, false, false);
    }

    private int lookup(int address, boolean write, boolean counted) {
        long line = (address & 0xffffffffL) / config.lineBytes;
        int set = (int) (line % config.sets);
        long tag = line / config.sets;
        int base = set * config.ways;
        clock++;
        for (int way = 0; way < config.ways; way++) {
            if (valid[base + way] && tags[base + way] == tag) {
                lastUse[base + way] = clock;
                if (write) dirty[base + way] = true;
                if (counted) hits++;
                return HIT;
            }
        }
        if (counted) misses++;
        int victim = victimIn(base);
        boolean evictedDirty = valid[victim] && dirty[victim];
        if (evictedDirty) writebacks++;
        valid[victim] = true; tags[victim] = tag; dirty[victim] = write; lastUse[victim] = clock;
        if (config.prefetchNextLine) prefetch(line + 1, victim);
        return evictedDirty ? MISS_EVICTED_DIRTY : MISS;
    }

    private int victimIn(int base) {
        int victim = base;
        for (int way = 0; way < config.ways; way++) {
            if (!valid[base + way]) return base + way;
            if (lastUse[base + way] < lastUse[victim]) victim = base + way;
        }
        return victim;
    }

    /** Free fill of {@code line}; never evicts the line that was just demand-filled. Not counted as an access. */
    private void prefetch(long line, int justFilled) {
        int set = (int) (line % config.sets);
        long tag = line / config.sets;
        int base = set * config.ways;
        for (int way = 0; way < config.ways; way++)
            if (valid[base + way] && tags[base + way] == tag) return;       // already resident
        int victim = victimIn(base);
        if (victim == justFilled) return;                                    // would only displace the demand line
        if (valid[victim] && dirty[victim]) writebacks++;                    // background write-back, no stall
        valid[victim] = true; tags[victim] = tag; dirty[victim] = false;
        lastUse[victim] = clock - 1;                                         // older than the demand line
        prefetches++;
    }

    /** True if the address is resident right now (no state change). */
    public boolean wouldHit(int address) {
        long line = (address & 0xffffffffL) / config.lineBytes;
        int base = (int) (line % config.sets) * config.ways;
        long tag = line / config.sets;
        for (int way = 0; way < config.ways; way++)
            if (valid[base + way] && tags[base + way] == tag) return true;
        return false;
    }

    public int hits() { return hits; }
    public int misses() { return misses; }
    public int accesses() { return hits + misses; }
    /** Dirty lines written back to the next level (demand and prefetch evictions). */
    public int writebacks() { return writebacks; }
    /** Lines brought in by the prefetcher. */
    public int prefetches() { return prefetches; }
}
