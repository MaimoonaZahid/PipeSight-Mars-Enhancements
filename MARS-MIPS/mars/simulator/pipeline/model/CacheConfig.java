package mars.simulator.pipeline.model;

/**
 * Geometry and miss cost of one cache (LRU, write-allocate). The same class describes a TLB: use the page size
 * as the line size, so a fully associative 4-entry TLB over 4 KB pages is
 * {@code new CacheConfig(4 * 4096, 4096, 4, penalty)}.
 *
 * <p>Optional behaviours (all off by default): a write buffer that hides store misses, write-back dirty-line
 * eviction cost, next-line prefetching, and (instruction caches) letting squashed wrong-path fetches touch the
 * cache.</p>
 */
public final class CacheConfig {
    public final int sizeBytes;
    public final int lineBytes;
    public final int ways;
    /** Extra cycles a miss costs on top of the normal one-cycle access. */
    public final int missPenalty;
    public final int sets;
    /**
     * Data caches only: a write buffer absorbs store misses, so a store never stalls the pipeline (the line is
     * still allocated). Loads always pay the miss penalty.
     */
    public final boolean writeBuffer;
    /**
     * Data caches only: extra cycles when a miss has to evict a dirty line (write-back cache). 0 = not modelled
     * (stores are treated as written through for free).
     */
    public final int writeBackPenalty;
    /** On a demand miss, also fill the next sequential line for free (a simple next-line prefetcher). */
    public final boolean prefetchNextLine;
    /**
     * Instruction caches only: the wrong-path instructions fetched before a flush also access this cache, so
     * they can evict useful lines or accidentally prefetch lines the correct path needs later. They cost no
     * time themselves (the flush bubbles already account for the cycles).
     */
    public final boolean wrongPathFetches;

    public CacheConfig(int sizeBytes, int lineBytes, int ways, int missPenalty) {
        this(sizeBytes, lineBytes, ways, missPenalty, false, 0, false, false);
    }

    public CacheConfig(int sizeBytes, int lineBytes, int ways, int missPenalty, boolean writeBuffer) {
        this(sizeBytes, lineBytes, ways, missPenalty, writeBuffer, 0, false, false);
    }

    private CacheConfig(int sizeBytes, int lineBytes, int ways, int missPenalty, boolean writeBuffer,
                        int writeBackPenalty, boolean prefetchNextLine, boolean wrongPathFetches) {
        if (!isPowerOfTwo(sizeBytes) || !isPowerOfTwo(lineBytes) || !isPowerOfTwo(ways))
            throw new IllegalArgumentException("cache size, line size and ways must be powers of two");
        if (lineBytes < 4) throw new IllegalArgumentException("line size must be at least one word");
        if ((long) lineBytes * ways > sizeBytes) throw new IllegalArgumentException("cache smaller than one set");
        if (missPenalty < 1) throw new IllegalArgumentException("miss penalty must be at least 1 cycle");
        if (writeBackPenalty < 0) throw new IllegalArgumentException("write-back penalty cannot be negative");
        this.sizeBytes = sizeBytes; this.lineBytes = lineBytes; this.ways = ways; this.missPenalty = missPenalty;
        this.sets = sizeBytes / (lineBytes * ways);
        this.writeBuffer = writeBuffer; this.writeBackPenalty = writeBackPenalty;
        this.prefetchNextLine = prefetchNextLine; this.wrongPathFetches = wrongPathFetches;
    }

    private static boolean isPowerOfTwo(int v) { return v > 0 && (v & (v - 1)) == 0; }

    /** A copy with a write buffer (true) or without. */
    public CacheConfig withWriteBuffer(boolean buffer) {
        return new CacheConfig(sizeBytes, lineBytes, ways, missPenalty, buffer, writeBackPenalty, prefetchNextLine, wrongPathFetches);
    }

    /** A copy that charges {@code penalty} extra cycles when a miss evicts a dirty line (0 turns it off). */
    public CacheConfig withWriteBack(int penalty) {
        return new CacheConfig(sizeBytes, lineBytes, ways, missPenalty, writeBuffer, penalty, prefetchNextLine, wrongPathFetches);
    }

    /** A copy with next-line prefetching on or off. */
    public CacheConfig withPrefetch(boolean prefetch) {
        return new CacheConfig(sizeBytes, lineBytes, ways, missPenalty, writeBuffer, writeBackPenalty, prefetch, wrongPathFetches);
    }

    /** A copy whose wrong-path fetches do (true) or do not touch the cache. */
    public CacheConfig withWrongPathFetches(boolean touch) {
        return new CacheConfig(sizeBytes, lineBytes, ways, missPenalty, writeBuffer, writeBackPenalty, prefetchNextLine, touch);
    }

    @Override public boolean equals(Object other) {
        if (!(other instanceof CacheConfig)) return false;
        CacheConfig o = (CacheConfig) other;
        return sizeBytes == o.sizeBytes && lineBytes == o.lineBytes && ways == o.ways && missPenalty == o.missPenalty
                && writeBuffer == o.writeBuffer && writeBackPenalty == o.writeBackPenalty
                && prefetchNextLine == o.prefetchNextLine && wrongPathFetches == o.wrongPathFetches;
    }
    @Override public int hashCode() {
        int h = (((sizeBytes * 31 + lineBytes) * 31 + ways) * 31 + missPenalty) * 31 + (writeBuffer ? 1 : 0);
        return ((h * 31 + writeBackPenalty) * 31 + (prefetchNextLine ? 1 : 0)) * 31 + (wrongPathFetches ? 1 : 0);
    }
    @Override public String toString() {
        return sizeBytes + "B/" + lineBytes + "B-line/" + (ways == 1 ? "direct" : ways + "-way") + "/miss=" + missPenalty
                + (writeBuffer ? "/write-buffer" : "") + (writeBackPenalty > 0 ? "/write-back=" + writeBackPenalty : "")
                + (prefetchNextLine ? "/prefetch" : "") + (wrongPathFetches ? "/wrong-path" : "");
    }
}
