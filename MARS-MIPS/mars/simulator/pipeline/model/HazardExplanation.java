package mars.simulator.pipeline.model;

import mars.simulator.pipeline.model.PipelineConfig;
import mars.simulator.pipeline.model.StallCause;

/**
 * Educational plain-English explanation for a single hazard event in the simulated pipeline.
 */
public class HazardExplanation {
    public final StallCause hazardType;
    public final String producerInstruction; // text + source line number, nullable
    public final String consumerInstruction; // text + source line number
    public final String register; // register name (e.g. "$t0"), nullable
    public final String producerReadyStage; // e.g. "end of MEM", "start of EX", nullable
    public final String consumerNeedStage; // e.g. "start of EX", "ID", nullable
    public final int stallCycles;
    public final int flushedCycles;
    public final PipelineConfig.ForwardingMode forwardingMode;
    public final String summary; // 1-2 sentence plain-English summary
    public final String detail; // 2-3 sentence beginner-friendly explanation
    public final String fixHint; // short tip to eliminate or reduce the hazard

    public final int producerLine;
    public final int consumerLine;
    public final int producerIndex;
    public final int consumerIndex;
    public final int registerNumber;
    public final int cycle; // 1-based cycle number where the stall/flush begins

    public HazardExplanation(StallCause hazardType,
                             String producerInstruction, int producerLine, int producerIndex,
                             String consumerInstruction, int consumerLine, int consumerIndex,
                             String register, int registerNumber,
                             String producerReadyStage, String consumerNeedStage,
                             int stallCycles, int flushedCycles, int cycle,
                             PipelineConfig.ForwardingMode forwardingMode,
                             String summary, String detail, String fixHint) {
        this.hazardType = hazardType;
        this.producerInstruction = producerInstruction;
        this.producerLine = producerLine;
        this.producerIndex = producerIndex;
        this.consumerInstruction = consumerInstruction;
        this.consumerLine = consumerLine;
        this.consumerIndex = consumerIndex;
        this.register = register;
        this.registerNumber = registerNumber;
        this.producerReadyStage = producerReadyStage;
        this.consumerNeedStage = consumerNeedStage;
        this.stallCycles = stallCycles;
        this.flushedCycles = flushedCycles;
        this.cycle = cycle;
        this.forwardingMode = forwardingMode;
        this.summary = summary;
        this.detail = detail;
        this.fixHint = fixHint;
    }

    public StallCause getHazardType() { return hazardType; }
    public String getProducerInstruction() { return producerInstruction; }
    public String getConsumerInstruction() { return consumerInstruction; }
    public String getRegister() { return register; }
    public String getProducerReadyStage() { return producerReadyStage; }
    public String getConsumerNeedStage() { return consumerNeedStage; }
    public int getStallCycles() { return stallCycles; }
    public int getFlushedCycles() { return flushedCycles; }
    public PipelineConfig.ForwardingMode getForwardingMode() { return forwardingMode; }
    public String getSummary() { return summary; }
    public String getDetail() { return detail; }
    public String getFixHint() { return fixHint; }
    public int getProducerLine() { return producerLine; }
    public int getConsumerLine() { return consumerLine; }
    public int getProducerIndex() { return producerIndex; }
    public int getConsumerIndex() { return consumerIndex; }
    public int getRegisterNumber() { return registerNumber; }
    public int getCycle() { return cycle; }

    @Override
    public String toString() {
        return summary;
    }

    /** Serializes this hazard explanation into a valid JSON object string. */
    public String toJson() {
        StringBuilder sb = new StringBuilder("{");
        sb.append("\"hazardType\":").append(q(hazardType == null ? "" : hazardType.name()));
        sb.append(",\"producerInstruction\":").append(producerInstruction == null ? "null" : q(producerInstruction));
        sb.append(",\"producerLine\":").append(producerLine);
        sb.append(",\"consumerInstruction\":").append(consumerInstruction == null ? "null" : q(consumerInstruction));
        sb.append(",\"consumerLine\":").append(consumerLine);
        sb.append(",\"register\":").append(register == null ? "null" : q(register));
        sb.append(",\"producerReadyStage\":").append(producerReadyStage == null ? "null" : q(producerReadyStage));
        sb.append(",\"consumerNeedStage\":").append(consumerNeedStage == null ? "null" : q(consumerNeedStage));
        sb.append(",\"stallCycles\":").append(stallCycles);
        sb.append(",\"flushedCycles\":").append(flushedCycles);
        sb.append(",\"cycle\":").append(cycle);
        sb.append(",\"forwardingMode\":").append(forwardingMode == null ? "null" : q(forwardingMode.name()));
        sb.append(",\"summary\":").append(q(summary));
        sb.append(",\"detail\":").append(q(detail));
        sb.append(",\"fixHint\":").append(q(fixHint));
        sb.append("}");
        return sb.toString();
    }

    private static String q(String value) {
        String text = value == null ? "" : value;
        return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\r", "\\r").replace("\n", "\\n") + "\"";
    }
}
