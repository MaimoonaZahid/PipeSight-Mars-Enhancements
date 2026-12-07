package mars.simulator.pipeline.model;

/**
 * Cause assigned to an attributed lost cycle. The first four are the classic hazards; the rest only occur
 * when the corresponding feature is enabled or the program does something unusual.
 *
 * <ul>
 *   <li>{@code MULTI_CYCLE}: a multiply/divide/FP/syscall holding the pipeline, or an instruction waiting for
 *       a late result (or an earlier writer, WAW) from an overlapped functional unit.</li>
 *   <li>{@code ICACHE_MISS}: fetch waiting on an instruction-cache miss (front-end bubble).</li>
 *   <li>{@code DCACHE_MISS}: extra MEM cycles of a load/store that missed in the data cache (the pipeline freezes).</li>
 *   <li>{@code EXCEPTION}: the flush when an exception sends fetch to the handler, and the flush on {@code eret}.</li>
 *   <li>{@code STRUCTURAL}: a structural hazard: instruction fetch losing the single shared memory port to a
 *       load/store, or an instruction waiting for a busy non-pipelined functional unit.</li>
 *   <li>{@code TLB_MISS}: address translation missed in the TLB (a page-table walk): a front-end bubble for an
 *       instruction fetch, a pipeline freeze in MEM for a load/store.</li>
 * </ul>
 *
 * New causes are appended so that ordinal-based consumers keep working.
 */
public enum StallCause { LOAD_USE, RAW_NO_FORWARD, BRANCH_OPERAND, CONTROL_FLUSH, MULTI_CYCLE, ICACHE_MISS, DCACHE_MISS, EXCEPTION, STRUCTURAL, TLB_MISS }
