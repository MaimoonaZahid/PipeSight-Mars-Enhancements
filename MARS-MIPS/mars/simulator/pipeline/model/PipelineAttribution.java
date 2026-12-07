package mars.simulator.pipeline.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import mars.simulator.pipeline.DynamicTraceRecorder;

/** Source-line attribution and counterfactual classification for schedule bubbles. */
public final class PipelineAttribution {
    public static final class StallEvent {
        public final StallCause cause;
        public final int consumerIndex;
        public final int producerIndex;
        public final int consumerLine;
        public final int producerLine;
        public final int register;
        public final boolean hardwareRemovable;
        StallEvent(StallCause cause, int consumerIndex, int producerIndex, int consumerLine,
                   int producerLine, int register, boolean hardwareRemovable) {
            this.cause = cause; this.consumerIndex = consumerIndex; this.producerIndex = producerIndex;
            this.consumerLine = consumerLine; this.producerLine = producerLine; this.register = register;
            this.hardwareRemovable = hardwareRemovable;
        }
    }

    public static final class LineAttribution {
        public final int sourceLine;
        public final int cyclesLost;
        public final Map<StallCause, Integer> cyclesByCause;
        public final List<Integer> producerLines;
        LineAttribution(int sourceLine, EnumMap<StallCause, Integer> causes, List<Integer> producers) {
            this.sourceLine = sourceLine;
            int total = 0; for (Integer value : causes.values()) total += value;
            this.cyclesLost = total;
            this.cyclesByCause = Collections.unmodifiableMap(new EnumMap<StallCause, Integer>(causes));
            this.producerLines = Collections.unmodifiableList(new ArrayList<Integer>(producers));
        }
    }

    public final List<LineAttribution> lines;
    public final List<StallEvent> events;
    private PipelineAttribution(List<LineAttribution> lines, List<StallEvent> events) {
        this.lines = Collections.unmodifiableList(lines);
        this.events = Collections.unmodifiableList(events);
    }

    public static PipelineAttribution build(DynamicTraceRecorder.TraceResult trace, PipelineSchedule schedule,
                                            PipelineConfig config, boolean computeCounterfactuals) {
        Map<Integer, EnumMap<StallCause, Integer>> byLine = new HashMap<Integer, EnumMap<StallCause, Integer>>();
        Map<Integer, List<Integer>> producers = new HashMap<Integer, List<Integer>>();
        List<StallEvent> events = new ArrayList<StallEvent>();
        // Build each alternative schedule ONCE and index its stall events. (The old code rebuilt
        // up to 72 schedules per stall event, which is quadratic and froze the UI on loops.)
        List<java.util.Set<String>> altPairs = new ArrayList<java.util.Set<String>>();
        List<java.util.Set<String>> altRegs = new ArrayList<java.util.Set<String>>();
        if (computeCounterfactuals) {
            for (PipelineConfig alternative : PipelineDesignSpace.hardwareAlternatives(trace, config)) {
                PipelineSchedule candidate = PipelineSchedule.build(trace, alternative);
                // A worse design cannot "remove" a stall by merely relabeling it.
                if (candidate.totalCycles() > schedule.totalCycles()) continue;
                java.util.Set<String> pairs = new java.util.HashSet<String>();
                java.util.Set<String> regs = new java.util.HashSet<String>();
                for (int c = 0; c < candidate.totalCycles(); c++) for (PipelineStage st : PipelineStage.values()) {
                    if (st == PipelineStage.BUBBLE) continue;
                    PipelineSchedule.Cell k = candidate.cell(c, st);
                    if (k.cause == null) continue;
                    pairs.add(k.consumerIndex + "|" + k.producerIndex);
                    regs.add(k.consumerIndex + "|" + k.producerIndex + "|" + k.register);
                }
                altPairs.add(pairs); altRegs.add(regs);
            }
        }
        for (int cycle = 0; cycle < schedule.totalCycles(); cycle++) {
            for (PipelineStage stage : PipelineStage.values()) {
                if (stage == PipelineStage.BUBBLE) continue;
                PipelineSchedule.Cell cell = schedule.cell(cycle, stage);
                if (cell.cause == null) continue;     // labelled bubbles and instructions held by a freeze
                int consumer = cell.consumerIndex >= 0 ? cell.consumerIndex : cell.producerIndex;
                if (consumer < 0 || consumer >= trace.entries.size()) continue;
                int producer = cell.producerIndex;
                int consumerLine = trace.entries.get(consumer).sourceLine;
                int producerLine = producer >= 0 && producer < trace.entries.size()
                        ? trace.entries.get(producer).sourceLine : consumerLine;
                EnumMap<StallCause, Integer> causes = byLine.get(consumerLine);
                if (causes == null) { causes = emptyCauses(); byLine.put(consumerLine, causes); }
                causes.put(cell.cause, causes.get(cell.cause) + 1);
                List<Integer> lineProducers = producers.get(consumerLine);
                if (lineProducers == null) { lineProducers = new ArrayList<Integer>(); producers.put(consumerLine, lineProducers); }
                if (!lineProducers.contains(producerLine)) lineProducers.add(producerLine);
                boolean removable = false;
                if (computeCounterfactuals) {
                    String pairKey = consumer + "|" + producer;
                    String regKey = pairKey + "|" + cell.register;
                    for (int a = 0; a < altPairs.size() && !removable; a++)
                        removable = cell.register < 0 ? !altPairs.get(a).contains(pairKey) : !altRegs.get(a).contains(regKey);
                }
                events.add(new StallEvent(cell.cause, consumer, producer, consumerLine, producerLine,
                        cell.register, removable));
            }
        }
        List<LineAttribution> result = new ArrayList<LineAttribution>();
        for (Integer line : byLine.keySet()) result.add(new LineAttribution(line, byLine.get(line), producers.get(line)));
        Collections.sort(result, (left, right) -> right.cyclesLost - left.cyclesLost);
        return new PipelineAttribution(result, events);
    }

    private static EnumMap<StallCause, Integer> emptyCauses() {
        EnumMap<StallCause, Integer> result = new EnumMap<StallCause, Integer>(StallCause.class);
        for (StallCause cause : StallCause.values()) result.put(cause, 0);
        return result;
    }
}
