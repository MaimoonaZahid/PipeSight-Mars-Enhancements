package mars.simulator.pipeline;

import mars.ProgramStatement;

/**
 * Simple heuristic-based hazard detector for educational pipeline visualization.
 * Detects RAW (read-after-write) hazards based on operand arrays and common
 * instruction patterns. This is intentionally conservative and non-invasive
 * (does not execute instructions).
 */
/** @deprecated Use {@link InstructionInfo} and {@code mars.simulator.pipeline.model.PipelineSchedule}. */
@Deprecated
public class HazardDetector {

    /**
     * Returns destination register for statement or -1 if none (store/branch/etc.)
     */
    public static int getDestinationRegister(ProgramStatement s) {
        if (s == null || s.getInstruction() == null) return -1;
        String name = s.getInstruction().getName();
        // common stores/branches that do not write registers
        String lower = name.toLowerCase();
        if (lower.equals("sw") || lower.equals("sb") || lower.equals("sh") ||
            lower.startsWith("b") || lower.equals("beq") || lower.equals("bne") ||
            lower.equals("j") || lower.equals("jr") ) {
            return -1;
        }
        int[] ops = s.getOperands();
        if (ops == null || ops.length == 0) return -1;
        // Heuristic: for R and many I instructions the first recorded operand is destination
        return ops[0];
    }

    /**
     * Returns true if consumer reads a register written by producer (RAW hazard).
     */
    public static boolean hasRawHazard(ProgramStatement producer, ProgramStatement consumer) {
        if (producer == null || consumer == null) return false;
        int dest = getDestinationRegister(producer);
        if (dest < 0) return false;
        int[] cop = consumer.getOperands();
        if (cop == null) return false;
        for (int r : cop) {
            if (r == dest) return true;
        }
        return false;
    }
}
