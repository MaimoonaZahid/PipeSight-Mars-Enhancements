package mars.simulator.pipeline.model;

/**
 * Cause assigned to an attributed bubble cycle. The model has separate instruction and data
 * memories and a multi-ported register file, so structural hazards do not occur and are
 * intentionally not represented.
 */
public enum StallCause { LOAD_USE, RAW_NO_FORWARD, BRANCH_OPERAND, CONTROL_FLUSH }
