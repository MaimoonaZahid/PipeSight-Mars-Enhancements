package mars.simulator.pipeline;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import mars.ProgramStatement;
import mars.simulator.pipeline.model.PipelineSchedule;
import mars.simulator.pipeline.model.PipelineStage;
import mars.simulator.pipeline.model.StallCause;

/** Pure presentation helpers derived only from a trace and PipelineSchedule. */
public final class PipelineStory {
    private PipelineStory() { }

    public static int clampCycle(int cycle, PipelineSchedule schedule) {
        if (schedule == null || schedule.totalCycles() == 0) return 0;
        return Math.max(0, Math.min(cycle, schedule.totalCycles() - 1));
    }

    public static double cardPosition(int instructionIndex, PipelineStage stage,
                                      int cycle, double progress, PipelineSchedule schedule) {
        if (schedule == null || instructionIndex < 0) return stage.ordinal();
        int current = schedule.stageAt(instructionIndex, clampCycle(cycle, schedule)).ordinal();
        int previous = cycle <= 0 ? current : schedule.stageAt(instructionIndex,
                clampCycle(cycle - 1, schedule)).ordinal();
        if (current >= PipelineStage.BUBBLE.ordinal()) return stage.ordinal();
        return previous + Math.max(0.0, Math.min(1.0, progress)) * (current - previous);
    }

    /** Short header marker for a trace that is not a complete run; empty string for a complete one. */
    public static String incompleteBanner(DynamicTraceRecorder.TraceResult trace) {
        return trace != null && trace.incompleteReason() != null ? "INCOMPLETE RUN \u00b7 " : "";
    }

    public static String summary(DynamicTraceRecorder.TraceResult trace, PipelineSchedule schedule) {
        if (trace == null || schedule == null) return "No analysis yet. Choose Analyze or Samples to begin.";
        int n = trace.entries.size();
        StringBuilder result = new StringBuilder();
        if (trace.incompleteReason() != null) result.append("INCOMPLETE RUN: ").append(trace.incompleteReason()).append(' ');
        result.append(n).append(" instructions, ").append(schedule.totalCycles()).append(" cycles, CPI ")
                .append(String.format("%.3f", schedule.statistics().cpi)).append(". ");
        int totalLost = 0;
        for (StallCause cause : StallCause.values()) {
            int count = schedule.statistics().cyclesLostByCause.get(cause).intValue();
            totalLost += count;
            if (count > 0) result.append("Lost: ").append(count).append(' ').append(cause).append(". ");
        }
        if (totalLost == 0) return result.append("No hazards detected; try another sample.").toString();
        int line = biggestOffenderLine(trace, schedule);
        if (line > 0) result.append("Biggest offender: line ").append(line).append('.');
        return result.toString();
    }

    public static String callout(DynamicTraceRecorder.TraceResult trace, PipelineSchedule schedule,
                                 int cycle) {
        if (trace == null || schedule == null || schedule.totalCycles() == 0) return "";
        int safeCycle = clampCycle(cycle, schedule);
        for (int stage = 0; stage < 5; stage++) {
            PipelineSchedule.Cell cell = schedule.cell(safeCycle, PipelineStage.values()[stage]);
            if (cell.cause != null) {
                String producer = instruction(trace, cell.producerIndex);
                String consumer = instruction(trace, cell.consumerIndex);
                String text = reason(cell.cause, producer, consumer);
                if (cell.ghostPc != null && trace.statementAt(cell.ghostPc.intValue()) != null)
                    text += " (squashed wrong-path fetch: "
                            + trace.statementAt(cell.ghostPc.intValue()).getPrintableBasicAssemblyStatement().trim() + ")";
                return text;
            }
        }
        return "";
    }

    public static String reason(StallCause cause, String producer, String consumer) {
        switch (cause) {
            case LOAD_USE: return producer + " in EX, " + consumer + " reads its result in ID: one load-use bubble";
            case RAW_NO_FORWARD: return producer + " produces a value before " + consumer + " can read it: RAW stall";
            case BRANCH_OPERAND: return consumer + " waits for " + producer + " before branch resolution: branch-operand stall";
            case CONTROL_FLUSH: return "Taken control transfer after " + producer + ": front-end flush bubble";
            case MULTI_CYCLE: return producer + " needs several execute cycles: the pipeline is held";
            case ICACHE_MISS: return consumer + " missed in the instruction cache: fetch is waiting for memory";
            case DCACHE_MISS: return producer + " missed in the data cache: the pipeline is held for the memory access";
            case EXCEPTION: return producer + " raised an exception or returns from one: younger instructions are flushed";
            case TLB_MISS: return consumer + " missed in the TLB: the address translation (page-table walk) holds things up";
            case STRUCTURAL: return consumer + " must wait: " + producer + " is using a shared hardware resource (memory port or functional unit)";
            default: return "Pipeline resource conflict between " + producer + " and " + consumer + ".";
        }
    }

    private static String instruction(DynamicTraceRecorder.TraceResult trace, int index) {
        if (index < 0 || index >= trace.entries.size()) return "pipeline control";
        ProgramStatement statement = trace.entries.get(index).statement;
        return statement == null ? "unknown instruction" : statement.getPrintableBasicAssemblyStatement();
    }

    private static int biggestOffenderLine(DynamicTraceRecorder.TraceResult trace, PipelineSchedule schedule) {
        Map<Integer, Integer> counts = new java.util.HashMap<Integer, Integer>();
        for (int cycle = 0; cycle < schedule.totalCycles(); cycle++) for (int stage = 0; stage < 5; stage++) {
            PipelineSchedule.Cell cell = schedule.cell(cycle, PipelineStage.values()[stage]);
            if (cell.cause == null || cell.consumerIndex < 0) continue;
            int line = trace.entries.get(cell.consumerIndex).sourceLine;
            counts.put(Integer.valueOf(line), Integer.valueOf(counts.containsKey(Integer.valueOf(line))
                    ? counts.get(Integer.valueOf(line)).intValue() + 1 : 1));
        }
        int bestLine = -1, bestCount = 0;
        for (Map.Entry<Integer, Integer> entry : counts.entrySet()) if (entry.getValue().intValue() > bestCount) {
            bestLine = entry.getKey().intValue(); bestCount = entry.getValue().intValue();
        }
        return bestLine;
    }
}
