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
        final List<Integer> wrongPath = new ArrayList<Integer>();   // squashed wrong-path fetch addresses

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
                if (cell.cause != null) {        // a labelled bubble, or an instruction held by a freeze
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
                if (bubbleCell.ghostPc != null) current.wrongPath.add(bubbleCell.ghostPc);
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

    /** " Squashed wrong-path fetch: `a`, `b`." for the incident, or "" if none was recorded. */
    private static String wrongPathText(Incident inc, DynamicTraceRecorder.TraceResult trace) {
        if (inc.wrongPath.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(" Squashed wrong-path fetch: ");
        int shown = 0;
        for (Integer pc : inc.wrongPath) {
            if (shown == 3) { sb.append(", ..."); break; }
            mars.ProgramStatement statement = trace.statementAt(pc.intValue());
            if (statement == null) continue;
            if (shown > 0) sb.append(", ");
            sb.append('`').append(statement.getPrintableBasicAssemblyStatement().trim()).append('`');
            shown++;
        }
        return shown == 0 ? "" : sb.append('.').toString();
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
        InstructionInfo producerInfo = producerEntry == null ? null : InstructionInfo.analyze(producerEntry);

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
            case MULTI_CYCLE: if (inc.producerIndex >= 0 && inc.producerIndex != inc.consumerIndex) {
                // Overlapped unit: the pipeline is not held, this instruction waits for a late result.
                stallCycles = inc.cycles;
                boolean reads = consumerEntry != null && InstructionInfo.analyze(consumerEntry).reads.contains(inc.register);
                readyStage = "end of the functional unit";
                needStage = reads ? "ID/EX (operand read)" : "WB order";
                String owner = prodClean != null ? prodClean : "an earlier instruction";
                summary = reads
                        ? "`" + consClean + "` needs " + regName + " from `" + owner + "`, which is still running in a multi-cycle unit: " + stallCycles
                                + (stallCycles == 1 ? " lost cycle." : " lost cycles.")
                        : "`" + consClean + "` writes " + regName + " but `" + owner + "` is still computing it; writes must complete in order (WAW): " + stallCycles
                                + (stallCycles == 1 ? " lost cycle." : " lost cycles.");
                detail = "The multiply/divide/FP operation runs in its own functional unit, so independent instructions keep flowing. Only an instruction that needs the result, or would overwrite it too early, has to wait.";
                fixHint = "Put independent instructions between the long-latency operation and its first use.";
                break;
            } else {
                stallCycles = inc.cycles;
                readyStage = "end of its last EX cycle";
                needStage = "next instruction entering EX";
                summary = "`" + consClean + "` needs " + (stallCycles + 1) + " execute cycles, so the whole pipeline is held for "
                        + (stallCycles == 1 ? "1 extra cycle." : stallCycles + " extra cycles.");
                detail = "Multiply, divide and some floating-point operations take several cycles in the execute stage. This model uses a single execute stage that is occupied until the operation finishes, so nothing behind it can advance (a separate, overlapped functional unit is not modelled).";
                fixHint = "Place independent work elsewhere, replace a multiply or divide by a shift or add where the operand is a power of two or a small constant, or use fewer expensive operations in the loop.";
                break;
            }
            case ICACHE_MISS: {
                stallCycles = inc.cycles;
                readyStage = "end of the cache fill";
                needStage = "IF stage";
                summary = "`" + consClean + "` was not in the instruction cache, so fetch waited " + stallCycles
                        + (stallCycles == 1 ? " cycle" : " cycles") + " for memory.";
                detail = "Instruction-cache miss. The line holding this instruction had to be fetched from the next level of memory before decode could receive it, leaving bubbles behind the previous instruction.";
                fixHint = "Keep hot loops small enough to stay in the instruction cache, and avoid code that jumps back and forth across distant addresses.";
                break;
            }
            case DCACHE_MISS: {
                stallCycles = inc.cycles;
                readyStage = "end of the cache fill";
                needStage = "MEM stage";
                summary = "`" + consClean + "` missed in the data cache, so the pipeline was held " + stallCycles
                        + (stallCycles == 1 ? " cycle" : " cycles") + " during MEM.";
                detail = "Data-cache miss. The load or store had to wait for the line to be fetched from the next level of memory. In this model the whole pipeline is frozen while that happens.";
                fixHint = "Improve locality: access arrays sequentially, reuse data while it is still in the cache, and avoid striding through memory with large steps.";
                break;
            }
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
            case EXCEPTION: {
                flushedCycles = inc.cycles;
                stallCycles = inc.cycles;
                readyStage = "EX/MEM stage";
                needStage = "IF stage";
                boolean aborted = producerEntry != null && producerEntry.raisedException();
                boolean trap = producerEntry != null && InstructionInfo.analyze(producerEntry).isSyscall;
                String origin = prodClean != null ? prodClean : "The instruction";
                summary = trap
                        ? "`" + origin + "` traps into the operating system: younger instructions are flushed and fetch restarts after the call ("
                                + stallCycles + (stallCycles == 1 ? " lost cycle)." : " lost cycles).") + wrongPathText(inc, trace)
                        : aborted
                        ? "`" + origin + "` raised an exception: it is aborted, younger instructions are flushed and fetch restarts at the handler ("
                                + stallCycles + (stallCycles == 1 ? " lost cycle)." : " lost cycles).") + wrongPathText(inc, trace)
                        : "`" + origin + "` returns from the exception handler; fetch ran on sequentially until it was decoded, so "
                                + stallCycles + (stallCycles == 1 ? " lost cycle." : " lost cycles.") + wrongPathText(inc, trace);
                detail = trap
                        ? "A syscall is a trap: the processor enters the kernel, so everything fetched behind it is thrown away and fetch restarts once it completes. Only the flush is charged here; the time the service itself takes is the separate syscall-latency option."
                        : aborted
                        ? "A synchronous exception (arithmetic overflow, trap or address error) is detected in EX or MEM. The faulting instruction never writes its result, every younger instruction in the pipeline is squashed, and the PC is set to the exception handler address."
                        : "eret reloads the PC from EPC. The pipeline had already fetched the instructions after it, which are not the ones to run next, so they are discarded.";
                fixHint = "Avoid the exception (for example, check for overflow with addu/addiu or test operands first). Exceptions are expensive because the whole pipeline is flushed.";
                break;
            }
            case TLB_MISS: {
                stallCycles = inc.cycles;
                boolean fetchSide = inc.consumerIndex == inc.producerIndex && producerEntry != null
                        && !InstructionInfo.analyze(producerEntry).isLoad && !InstructionInfo.analyze(producerEntry).isStore;
                readyStage = "end of the page-table walk";
                needStage = fetchSide ? "IF stage" : "MEM stage";
                summary = fetchSide
                        ? "`" + consClean + "` was on a page that was not in the TLB, so fetch waited " + stallCycles
                                + (stallCycles == 1 ? " cycle" : " cycles") + " for address translation."
                        : "`" + consClean + "` touched a page that was not in the TLB, so the pipeline was held " + stallCycles
                                + (stallCycles == 1 ? " cycle" : " cycles") + " for address translation.";
                detail = "TLB miss: the virtual-to-physical translation was not cached, so the hardware (or OS) had to walk the page table before the access could proceed.";
                fixHint = "Keep the working set within a few pages: access memory sequentially and avoid scattering data over many pages.";
                break;
            }
            case STRUCTURAL: {
                stallCycles = inc.cycles;
                boolean unitBusy = producerEntry != null && config.latencies.overlapped
                        && ExecuteLatencies.unitFor(InstructionInfo.analyze(producerEntry).mnemonic) != ExecuteLatencies.Unit.NONE;
                String owner = prodClean != null ? prodClean : "an earlier instruction";
                if (unitBusy) {
                    readyStage = "end of the earlier operation";
                    needStage = "EX stage";
                    summary = "`" + consClean + "` needs the same non-pipelined functional unit as `" + owner + "`, which is still busy, so it waits "
                            + stallCycles + (stallCycles == 1 ? " cycle." : " cycles.");
                    detail = "Structural hazard: integer multiply/divide and FP divide/square-root units are not pipelined, so a new operation cannot start until the previous one has finished.";
                    fixHint = "Separate independent multiplies/divides with other work, or use fewer of them in a row.";
                } else {
                    readyStage = "end of MEM";
                    needStage = "IF stage";
                    summary = "`" + consClean + "` could not be fetched for " + stallCycles + (stallCycles == 1 ? " cycle" : " cycles")
                            + " because `" + owner + "` was using the single shared memory port in MEM.";
                    detail = "Structural hazard: with one memory port shared by instructions and data, a load or store in MEM has priority and instruction fetch must wait, leaving a bubble behind the previous instruction.";
                    fixHint = "Use separate instruction and data memories (or caches), or schedule fewer loads/stores close together.";
                }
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
                        + " (" + branchPolicyName(config.branchPolicy) + "), so " + flushWord + wrongPathText(inc, trace);
                detail = "Control hazard caused by a change in program flow. Sequential instructions were fetched into the pipeline before the branch direction was confirmed. When resolved taken in "
                        + config.branchResolutionStage.name() + ", instructions on the incorrect path were discarded and replaced with bubbles.";
                fixHint = "Enable dynamic branch prediction (such as 2-bit predictor) to reduce mispredictions, enable delay slots, or resolve branches earlier in ID.";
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
        if (reg >= 34 && reg <= 41) return "$fcc" + (reg - 34);          // coprocessor-1 condition flags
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

