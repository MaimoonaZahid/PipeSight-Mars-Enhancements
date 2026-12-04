package mars.simulator.pipeline.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import mars.simulator.pipeline.DynamicTraceRecorder;
import mars.simulator.pipeline.InstructionInfo;

/** Predict-first scoring and misconception diagnosis for the teaching UI. */
public final class PredictFirstAnalyzer {
    private PredictFirstAnalyzer() { }

    public enum Mutant {
        FORWARDS_LOAD_FROM_EX("Forwards a load result from EX, so load-use stalls disappear."),
        IGNORES_SAME_CYCLE_RF_WRITE("Does not see a register-file write in the same cycle as a read."),
        BRANCH_PENALTY_ZERO("Treats every taken-branch penalty as zero."),
        BRANCH_PENALTY_CONSTANT_TWO("Assumes every taken branch costs exactly two cycles."),
        STORE_BASE_EQUALS_DATA("Treats a store's base and data operands as the same dependency."),
        FORGETS_HI_LO("Does not model HI/LO dependences."),
        FORWARDING_REMOVES_ALL("Assumes enabling forwarding removes every stall."),
        NO_FORWARDING("Assumes forwarding is unavailable." );

        public final String description;
        Mutant(String description) { this.description = description; }
    }

    public static final class InstructionPrediction {
        public final int instructionIndex;
        public final int stallCycles;
        InstructionPrediction(int instructionIndex, int stallCycles) {
            this.instructionIndex = instructionIndex; this.stallCycles = stallCycles;
        }
    }

    public static final class Diagnosis {
        public final List<Mutant> bestMatches;
        public final int bestAgreement;
        public final int comparedAnswers;
        public final String feedback;
        public final String followUpExercise;
        public Diagnosis(List<Mutant> bestMatches, int bestAgreement, int comparedAnswers) {
            this(bestMatches, bestAgreement, comparedAnswers, null, null);
        }
        private Diagnosis(List<Mutant> bestMatches, int bestAgreement, int comparedAnswers,
                          String feedback, String followUpExercise) {
            this.bestMatches = Collections.unmodifiableList(new ArrayList<Mutant>(bestMatches));
            this.bestAgreement = bestAgreement; this.comparedAnswers = comparedAnswers;
            Mutant first = bestMatches.isEmpty() ? null : bestMatches.get(0);
            this.feedback = feedback == null
                    ? (first == null ? "No prediction matched." : first.description) : feedback;
            this.followUpExercise = followUpExercise == null ? exercise(first) : followUpExercise;
        }
        private static String exercise(Mutant mutant) {
            if (mutant == null) return "Repeat the prediction with the producer and consumer stages labeled.";
            switch (mutant) {
                case FORWARDS_LOAD_FROM_EX: return "Predict lw/add and lw/sw-data side by side; mark when the value first exists.";
                case IGNORES_SAME_CYCLE_RF_WRITE: return "Compare a dependent instruction with zero, one, and two independent gaps.";
                case BRANCH_PENALTY_ZERO: case BRANCH_PENALTY_CONSTANT_TWO: return "Predict the same taken branch resolved in ID, EX, and MEM.";
                case STORE_BASE_EQUALS_DATA: return "Predict lw followed by sw using the loaded register as data, then as the base.";
                case FORGETS_HI_LO: return "Trace mult/mflo and mthi/mfhi as pseudo-register dependencies.";
                default: return "Repeat the trace with forwarding disabled and enabled, identifying each producer stage.";
            }
        }
    }

    public static List<InstructionPrediction> predict(List<DynamicTraceRecorder.TraceEntry> trace,
                                                       PipelineConfig config, Mutant mutant) {
        PipelineConfig modelConfig = configFor(config, mutant);
        PipelineSchedule schedule = PipelineSchedule.build(DynamicTraceRecorder.TraceResult.synthetic(trace), modelConfig);
        int[] counts = counts(trace, schedule, mutant);
        List<InstructionPrediction> result = new ArrayList<InstructionPrediction>();
        for (int i = 0; i < counts.length; i++) result.add(new InstructionPrediction(i, counts[i]));
        return Collections.unmodifiableList(result);
    }

    public static Diagnosis diagnose(List<DynamicTraceRecorder.TraceEntry> trace,
                                     PipelineConfig config, Map<Integer,Integer> studentAnswers) {
        int[] truth = truthCounts(trace, config);
        int compared = studentAnswers == null ? 0 : studentAnswers.size();
        boolean fullyCorrect = compared >= truth.length;
        if (fullyCorrect) {
            for (int i = 0; i < truth.length; i++) {
                Integer answer = studentAnswers.get(Integer.valueOf(i));
                if (answer == null || answer.intValue() != truth[i]) {
                    fullyCorrect = false;
                    break;
                }
            }
        }
        if (fullyCorrect) {
            return new Diagnosis(Collections.<Mutant>emptyList(), compared, compared,
                    "No misconception detected.", "Try a more challenging sample to compare forwarding and control hazards.");
        }

        List<Mutant> discriminating = new ArrayList<Mutant>();
        for (Mutant mutant : Mutant.values()) {
            if (differsFromTruth(predict(trace, config, mutant), truth)) discriminating.add(mutant);
        }
        if (discriminating.isEmpty()) {
            return new Diagnosis(Collections.<Mutant>emptyList(), 0, compared,
                    "Program cannot discriminate among the mutants.",
                    "Choose a sample with a load-use, forwarding, or control hazard.");
        }

        int best = -1; List<Mutant> matches = new ArrayList<Mutant>();
        for (Mutant mutant : discriminating) {
            int agreement = agreement(predict(trace, config, mutant), studentAnswers);
            if (agreement > best) { best = agreement; matches.clear(); }
            if (agreement == best) matches.add(mutant);
        }
        if (matches.size() > 1) {
            return new Diagnosis(matches, best, compared,
                    "Ambiguous: " + matches,
                    "Use the next separating sample: " + matches);
        }
        Mutant match = matches.get(0);
        return new Diagnosis(matches, Math.max(0, best), compared, match.description, Diagnosis.exercise(match));
    }

    /** Selects the sample with the most distinct predictions among tied mutants. */
    public static int selectNextSample(List<List<DynamicTraceRecorder.TraceEntry>> samples,
                                       PipelineConfig config, List<Mutant> tiedMutants) {
        if (samples == null || samples.isEmpty() || tiedMutants == null || tiedMutants.size() < 2) return -1;
        int bestIndex = -1;
        int bestSeparation = -1;
        for (int sampleIndex = 0; sampleIndex < samples.size(); sampleIndex++) {
            Set<String> signatures = new HashSet<String>();
            for (Mutant mutant : tiedMutants) signatures.add(signature(predict(samples.get(sampleIndex), config, mutant)));
            if (signatures.size() > bestSeparation) {
                bestSeparation = signatures.size();
                bestIndex = sampleIndex;
            }
        }
        return bestIndex;
    }

    private static int[] truthCounts(List<DynamicTraceRecorder.TraceEntry> trace, PipelineConfig config) {
        PipelineSchedule schedule = PipelineSchedule.build(
                DynamicTraceRecorder.TraceResult.synthetic(trace), config);
        int[] result = new int[trace.size()];
        for (int cycle = 0; cycle < schedule.totalCycles(); cycle++) {
            for (int stage = 0; stage < 5; stage++) {
                PipelineSchedule.Cell cell = schedule.cell(cycle, PipelineStage.values()[stage]);
                if (cell.cause != null && cell.consumerIndex >= 0) result[cell.consumerIndex]++;
            }
        }
        return result;
    }

    private static boolean differsFromTruth(List<InstructionPrediction> predictions, int[] truth) {
        for (InstructionPrediction prediction : predictions)
            if (prediction.stallCycles != truth[prediction.instructionIndex]) return true;
        return false;
    }

    private static String signature(List<InstructionPrediction> predictions) {
        StringBuilder result = new StringBuilder();
        for (InstructionPrediction prediction : predictions) result.append(prediction.stallCycles).append(',');
        return result.toString();
    }

    /** Returns the exact per-instruction score for a selected model. */
    public static Map<Integer,Boolean> scorePerInstruction(
            List<DynamicTraceRecorder.TraceEntry> trace, PipelineConfig config,
            Map<Integer,Integer> studentAnswers, Mutant mutant) {
        Map<Integer,Boolean> result = new java.util.LinkedHashMap<Integer,Boolean>();
        if (studentAnswers == null) return result;
        for (InstructionPrediction prediction : predict(trace, config, mutant)) {
            Integer answer = studentAnswers.get(Integer.valueOf(prediction.instructionIndex));
            result.put(Integer.valueOf(prediction.instructionIndex),
                    Boolean.valueOf(answer != null && answer.intValue() == prediction.stallCycles));
        }
        return result;
    }

    /**
     * The model a student with the given misconception is effectively reasoning with. A mutant
     * changes exactly one assumption of the configured machine and leaves everything else alone,
     * so a mismatch can be attributed to that assumption alone.
     */
    private static PipelineConfig configFor(PipelineConfig base, Mutant mutant) {
        switch (mutant) {
            case IGNORES_SAME_CYCLE_RF_WRITE:
                return new PipelineConfig(base.forwardingMode, false,
                        base.branchResolutionStage, base.branchPolicy, base.delaySlotEnabled, base.predictorTableSize);
            case NO_FORWARDING:
                return new PipelineConfig(PipelineConfig.ForwardingMode.NONE, base.regFileWritesFirstHalf,
                        base.branchResolutionStage, base.branchPolicy, base.delaySlotEnabled, base.predictorTableSize);
            default: return base; // FORGETS_HI_LO is applied by include(); the rest by counts()
        }
    }

    private static int[] counts(List<DynamicTraceRecorder.TraceEntry> trace,
                                PipelineSchedule schedule, Mutant mutant) {
        int[] result = new int[trace.size()];
        for (int cycle = 0; cycle < schedule.totalCycles(); cycle++) {
            for (int stageIndex = 0; stageIndex < 5; stageIndex++) {
                PipelineStage stage = PipelineStage.values()[stageIndex];
                PipelineSchedule.Cell cell = schedule.cell(cycle, stage);
                if (cell.cause == null) continue;
                int consumer = cell.consumerIndex;
                if (consumer >= 0 && consumer < result.length && include(cell, mutant)) result[consumer]++;
            }
        }
        if (mutant == Mutant.BRANCH_PENALTY_CONSTANT_TWO) {
            for (int i = 0; i < trace.size(); i++) {
                InstructionInfo info = InstructionInfo.analyze(trace.get(i).statement);
                boolean taken = trace.get(i).isTaken() != null && trace.get(i).isTaken().booleanValue();
                if ((info.isBranch || info.isJump) && taken) result[i] = 2;
            }
        }
        if (mutant == Mutant.STORE_BASE_EQUALS_DATA) {
            for (int i = 1; i < trace.size(); i++) {
                InstructionInfo consumer = InstructionInfo.analyze(trace.get(i).statement);
                if (!consumer.isStore) continue;
                for (int p = i - 1; p >= 0; p--) {
                    InstructionInfo producer = InstructionInfo.analyze(trace.get(p).statement);
                    if (producer.isLoad && intersects(producer.writes, consumer.reads)) { result[i]++; break; }
                    if (!producer.writes.isEmpty()) break;
                }
            }
        }
        return result;
    }

    private static boolean include(PipelineSchedule.Cell cell, Mutant mutant) {
        if (mutant == Mutant.FORWARDS_LOAD_FROM_EX && cell.cause == StallCause.LOAD_USE) return false;
        if (mutant == Mutant.BRANCH_PENALTY_ZERO && cell.cause == StallCause.CONTROL_FLUSH) return false;
        if (mutant == Mutant.FORWARDING_REMOVES_ALL) return false;
        if (mutant == Mutant.FORGETS_HI_LO && (cell.register == 32 || cell.register == 33)) return false;
        return true;
    }

    private static int agreement(List<InstructionPrediction> expected, Map<Integer,Integer> answers) {
        if (answers == null) return 0;
        int result = 0;
        for (InstructionPrediction prediction : expected) {
            Integer answer = answers.get(Integer.valueOf(prediction.instructionIndex));
            if (answer != null && answer.intValue() == prediction.stallCycles) result++;
        }
        return result;
    }

    private static boolean intersects(mars.simulator.pipeline.RegSet a,
                                      mars.simulator.pipeline.RegSet b) {
        for (int i = 0; i < 128; i++) if (a.contains(i) && b.contains(i)) return true;
        return false;
    }
}
