package mars.simulator.pipeline.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import mars.mips.hardware.RegisterFile;
import mars.simulator.pipeline.DynamicTraceRecorder;
import mars.simulator.pipeline.InstructionInfo;
import mars.simulator.pipeline.model.PipelineConfig;
import mars.simulator.pipeline.model.PipelineSchedule;
import mars.simulator.pipeline.model.PipelineStage;
import mars.simulator.pipeline.model.StallCause;

/**
 * Generates educational plain-English explanations for pipeline stalls and flushes.
 * Explanations are derived directly from the analyzer's existing schedule bubbles
 * so stall counts and causes can never disagree with simulation results.
 */
public final class HazardExplainer {

    private HazardExplainer() { }

    private static final class Incident {
        final StallCause cause;
        final int producerIndex;
        final int consumerIndex;
        final int register;
        final int startCycle; // 1-based cycle
        int cycles;

        Incident(StallCause cause, int producerIndex, int consumerIndex, int register, int startCycle) {
            this.cause = cause;
            this.producerIndex = producerIndex;
            this.consumerIndex = consumerIndex;
            this.register = register;
            this.startCycle = startCycle;
            this.cycles = 1;
        }
    }

    /**
     * Explains all hazard events in the provided schedule.
     */
    public static List<HazardExplanation> explain(DynamicTraceRecorder.TraceResult trace,
                                                  PipelineSchedule schedule,
                                                  PipelineConfig config) {
        if (trace == null || schedule == null) {
            return Collections.emptyList();
        }
        PipelineConfig effectiveConfig = config == null ? PipelineConfig.defaults() : config;

        List<Incident> incidents = new ArrayList<Incident>();
        Incident current = null;

        for (int c = 0; c < schedule.totalCycles(); c++) {
            PipelineSchedule.Cell bubbleCell = null;
            for (PipelineStage stage : PipelineStage.values()) {
                if (stage == PipelineStage.BUBBLE) continue;
                PipelineSchedule.Cell cell = schedule.cell(c, stage);
                if (cell.isBubble() && cell.cause != null) {
                    bubbleCell = cell;
                    break;
                }
            }

            if (bubbleCell != null) {
                if (current != null && current.cause == bubbleCell.cause
                        && current.producerIndex == bubbleCell.producerIndex
                        && current.consumerIndex == bubbleCell.consumerIndex
                        && current.register == bubbleCell.register) {
                    current.cycles++;
                } else {
                    current = new Incident(bubbleCell.cause, bubbleCell.producerIndex,
                            bubbleCell.consumerIndex, bubbleCell.register, c + 1);
                    incidents.add(current);
                }
            } else {
                current = null;
            }
        }

        List<HazardExplanation> explanations = new ArrayList<HazardExplanation>();
        for (Incident inc : incidents) {
            explanations.add(createExplanation(inc, trace, schedule, effectiveConfig));
        }

        return Collections.unmodifiableList(explanations);
    }

    /** Convenience overload using default configuration. */
    public static List<HazardExplanation> explain(DynamicTraceRecorder.TraceResult trace,
                                                  PipelineSchedule schedule) {
        return explain(trace, schedule, PipelineConfig.defaults());
    }

    private static HazardExplanation createExplanation(Incident inc,
                                                       DynamicTraceRecorder.TraceResult trace,
                                                       PipelineSchedule schedule,
                                                       PipelineConfig config) {
        DynamicTraceRecorder.TraceEntry consumerEntry = (inc.consumerIndex >= 0 && inc.consumerIndex < trace.entries.size())
                ? trace.entries.get(inc.consumerIndex) : null;
        DynamicTraceRecorder.TraceEntry producerEntry = (inc.producerIndex >= 0 && inc.producerIndex < trace.entries.size())
                ? trace.entries.get(inc.producerIndex) : null;

        String consClean = getInstructionText(consumerEntry);
        int consLine = consumerEntry == null ? -1 : consumerEntry.sourceLine;
        String consumerInst = consClean + (consLine > 0 ? " (line " + consLine + ")" : "");

        String prodClean = producerEntry == null ? null : getInstructionText(producerEntry);
        int prodLine = producerEntry == null ? -1 : producerEntry.sourceLine;
        String producerInst = prodClean == null ? null : (prodClean + (prodLine > 0 ? " (line " + prodLine + ")" : ""));

        String regName = getRegisterName(inc.register);
        InstructionInfo producerInfo = producerEntry == null ? null : InstructionInfo.analyze(producerEntry.statement);

        String readyStage = null;
        String needStage = null;
        int stallCycles = 0;
        int flushedCycles = 0;
        String summary = "";
        String detail = "";
        String fixHint = "";

        int prodWbCycle = findCycleForStage(schedule, inc.producerIndex, PipelineStage.WB);
        int consIdCycle = findCycleForStage(schedule, inc.consumerIndex, PipelineStage.ID);

        switch (inc.cause) {
            case LOAD_USE: {
                stallCycles = inc.cycles;
                readyStage = "end of MEM";
                needStage = "start of EX";
                String stallWord = stallCycles == 1 ? "1 stall is inserted." : stallCycles + " stalls are inserted.";
                summary = "`" + prodClean + "` produces " + (regName != null ? regName : "operand")
                        + " at the end of MEM, but `" + consClean + "` needs it at the start of EX. Even with forwarding, the value is one cycle late, so "
                        + stallWord;
                detail = "Load instructions retrieve data from memory at the end of the MEM stage. Because the dependent consumer requires the operand at the start of Execute (EX), hardware forwarding cannot bypass the value backward in time. A bubble is inserted into EX to hold the consumer in ID for one extra cycle so the value can be forwarded from the end of MEM into EX.";
                fixHint = "Insert an independent instruction between the load and its dependent consumer, or reorder instructions so loaded values are not read immediately.";
                break;
            }
            case RAW_NO_FORWARD: {
                stallCycles = inc.cycles;
                readyStage = config.regFileWritesFirstHalf ? "first half of WB" : "end of WB";
                needStage = "ID (register read)";
                String wbPart = prodWbCycle > 0 ? " in WB (cycle " + prodWbCycle + ")" : " in WB";
                String idPart = consIdCycle > 0 ? " in ID (cycle " + consIdCycle + ")" : " in ID";
                String stallWord = stallCycles == 1 ? "1 stall is inserted." : stallCycles + " stalls are inserted.";
                summary = "`" + prodClean + "` writes " + (regName != null ? regName : "operand") + wbPart
                        + ", but `" + consClean + "` reads " + (regName != null ? regName : "it") + idPart
                        + ". With forwarding OFF it must wait for the write-back, so " + stallWord;
                detail = "Read-After-Write (RAW) data hazard without forwarding. The consumer requires the register in the Instruction Decode (ID) stage. Because forwarding is disabled, the pipeline cannot bypass data from EX or MEM and must stall until the producer finishes Write-Back (WB) and updates the register file.";
                fixHint = "Enable FULL forwarding in the pipeline configuration, or schedule independent instructions between the producer and consumer.";
                break;
            }
            case BRANCH_OPERAND: {
                stallCycles = inc.cycles;
                boolean loadProducer = producerInfo != null && producerInfo.isLoad;
                readyStage = loadProducer ? "end of MEM" : "end of EX";
                needStage = "ID (branch compare)";
                String waitWord = stallCycles == 1 ? "1 cycle." : stallCycles + " cycles.";
                summary = "`" + consClean + "` compares " + (regName != null ? regName : "operand") + " in ID, but `"
                        + prodClean + "` has not produced " + (regName != null ? regName : "it") + " yet, so the branch waits "
                        + waitWord;
                detail = "Branch resolution is configured in the ID stage to reduce branch misprediction penalties. However, comparing operands in ID requires them earlier than the normal EX stage. Because the producer has not completed execution, forwarding cannot supply the operand in time, forcing the branch to wait.";
                fixHint = "Place independent instructions before the branch, or change the branch resolution stage to EX.";
                break;
            }
            case CONTROL_FLUSH: {
                flushedCycles = inc.cycles;
                stallCycles = inc.cycles;
                readyStage = config.branchResolutionStage.name() + " stage";
                needStage = "IF stage";
                String branchText = prodClean != null ? prodClean : (consClean != null ? consClean : "Branch/jump");
                String flushWord = flushedCycles == 1
                        ? "1 instruction fetched after it was on the wrong path and was flushed (1 lost cycle)."
                        : flushedCycles + " instructions fetched after it were on the wrong path and are flushed (" + flushedCycles + " lost cycles).";
                summary = "`" + branchText + "` is resolved in " + config.branchResolutionStage.name()
                        + " (" + branchPolicyName(config.branchPolicy) + "), so " + flushWord;
                detail = "Control hazard caused by a change in program flow. Sequential instructions were fetched into the pipeline before the branch direction was confirmed. When resolved taken in "
                        + config.branchResolutionStage.name() + ", instructions on the incorrect path were discarded and replaced with bubbles.";
                fixHint = "Enable dynamic branch prediction (such as 2-bit predictor) to reduce mispredictions, enable delay slots, or resolve branches earlier in ID.";
                break;
            }
            case STRUCTURAL: {
                stallCycles = inc.cycles;
                readyStage = "resource in use";
                needStage = "resource requested";
                String waitWord = stallCycles == 1 ? "1 cycle." : stallCycles + " cycles.";
                String instA = prodClean != null ? prodClean : "Previous instruction";
                String instB = consClean != null ? consClean : "Current instruction";
                summary = "`" + instA + "` and `" + instB + "` need the same hardware resource in the same cycle, so `"
                        + instB + "` waits " + waitWord;
                detail = "Structural hazard caused by hardware resource contention. Multiple pipeline stages requested access to the same functional unit or memory port simultaneously. Because the hardware cannot service both requests in parallel, one instruction must stall.";
                fixHint = "Separate instruction and data memories (Harvard architecture), add extra register file ports, or reschedule instructions.";
                break;
            }
        }

        return new HazardExplanation(inc.cause, producerInst, prodLine, inc.producerIndex,
                consumerInst, consLine, inc.consumerIndex,
                regName, inc.register, readyStage, needStage,
                stallCycles, flushedCycles, inc.startCycle, config.forwardingMode,
                summary, detail, fixHint);
    }

    private static String branchPolicyName(PipelineConfig.BranchPolicy policy) {
        if (policy == null) return "stall policy";
        switch (policy) {
            case STALL: return "stall policy";
            case PREDICT_NOT_TAKEN: return "predict not taken";
            case ONE_BIT: return "1-bit predictor";
            case TWO_BIT: return "2-bit predictor";
            default: return policy.name();
        }
    }

    public static String getInstructionText(DynamicTraceRecorder.TraceEntry entry) {
        if (entry == null || entry.statement == null) return "instruction";
        String src = entry.statement.getSource();
        if (src != null && !src.trim().isEmpty()) {
            return src.trim();
        }
        String basic = entry.statement.getPrintableBasicAssemblyStatement();
        if (basic != null && !basic.trim().isEmpty()) {
            return basic.trim();
        }
        return "instruction";
    }

    public static String getRegisterName(int reg) {
        if (reg < 0) return null;
        if (reg >= 0 && reg < 32) {
            try {
                return RegisterFile.getRegisters()[reg].getName();
            } catch (Exception ignored) {
                return "$" + reg;
            }
        }
        if (reg == 32) return "$hi";
        if (reg == 33) return "$lo";
        if (reg >= 64 && reg <= 95) return "$f" + (reg - 64);
        if (reg >= 96 && reg <= 127) return "$c" + (reg - 96);
        return "$" + reg;
    }

    private static int findCycleForStage(PipelineSchedule schedule, int instructionIndex, PipelineStage targetStage) {
        if (schedule == null || instructionIndex < 0) return -1;
        for (int c = 0; c < schedule.totalCycles(); c++) {
            if (schedule.stageAt(instructionIndex, c) == targetStage) {
                return c + 1; // 1-based cycle
            }
        }
        return -1;
    }
}

