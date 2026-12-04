package test.pipeline;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Collections;

import mars.Globals;
import mars.ProgramStatement;
import mars.mips.instructions.BasicInstruction;
import mars.simulator.pipeline.DynamicTraceRecorder;
import mars.simulator.pipeline.model.PipelineConfig;
import mars.simulator.pipeline.model.PredictFirstAnalyzer;
import mars.simulator.pipeline.model.PipelineSchedule;
import mars.simulator.pipeline.model.PipelineStage;

/** Prints the mutant confusion matrix and verifies its diagonal on teaching fixtures. */
public final class PredictFirstAnalyzerTest {
    private static final int BASE = 0x00400000;

    public static void main(String[] args) {
        Globals.initialize(false);
        PipelineConfig config = new PipelineConfig(PipelineConfig.ForwardingMode.FULL, true,
                PipelineConfig.BranchResolutionStage.ID, PipelineConfig.BranchPolicy.PREDICT_NOT_TAKEN,
                false, 8);
        List<List<DynamicTraceRecorder.TraceEntry>> fixtures = fixtures();
        PipelineConfig exMem = new PipelineConfig(PipelineConfig.ForwardingMode.EX_MEM_ONLY, true,
                PipelineConfig.BranchResolutionStage.ID, PipelineConfig.BranchPolicy.PREDICT_NOT_TAKEN, false, 8);
        for (PipelineConfig machine : new PipelineConfig[] {config, exMem}) {
            for (PredictFirstAnalyzer.Mutant source : PredictFirstAnalyzer.Mutant.values()) {
                boolean observable = false;
                List<Map<Integer,Integer>> answers = new ArrayList<Map<Integer,Integer>>();
                for (List<DynamicTraceRecorder.TraceEntry> fixture : fixtures) {
                    Map<Integer,Integer> predicted = predictionMap(fixture, machine, source);
                    answers.add(predicted);
                    if (!predicted.equals(truth(fixture, machine))) observable = true;
                }
                PredictFirstAnalyzer.Diagnosis diagnosis = diagnose(fixtures, answers, machine);
                if (observable)
                    check(diagnosis.bestMatches.contains(source) && diagnosis.bestMatches.size() == 1,
                            "mutant " + source + " on " + machine.forwardingMode + " diagnosed as " + diagnosis.bestMatches);
                else
                    System.out.println("  (" + source + " is not observable on " + machine.forwardingMode
                            + " with these fixtures; correctly not asserted)");
            }
        }
        int[][] matrix = new int[PredictFirstAnalyzer.Mutant.values().length][PredictFirstAnalyzer.Mutant.values().length];
        for (PredictFirstAnalyzer.Mutant source : PredictFirstAnalyzer.Mutant.values()) {
            List<Map<Integer,Integer>> answers = new ArrayList<Map<Integer,Integer>>();
            for (List<DynamicTraceRecorder.TraceEntry> fixture : fixtures)
                answers.add(predictionMap(fixture, exMem, source));
            for (PredictFirstAnalyzer.Mutant match : diagnose(fixtures, answers, exMem).bestMatches)
                matrix[source.ordinal()][match.ordinal()]++;
        }
        System.out.println("PredictFirst confusion matrix on EX/MEM-only (rows=generated, columns=diagnosed):");
        for (int row = 0; row < matrix.length; row++) {
            System.out.println(PredictFirstAnalyzer.Mutant.values()[row] + " " + Arrays.toString(matrix[row]));
        }
        System.out.println("PredictFirstAnalyzerTest: PASS");
        testCorrectStudentHasNoDiagnosis(fixtures.get(0), config);
        testTiedMutantsAreAmbiguous(fixtures.get(0), config);
        testIndistinguishableProgramIsReported(fixtures.get(1), config);
        check(PredictFirstAnalyzer.selectNextSample(fixtures, config,
                Arrays.asList(PredictFirstAnalyzer.Mutant.FORWARDS_LOAD_FROM_EX,
                        PredictFirstAnalyzer.Mutant.NO_FORWARDING)) >= 0,
                "separating sample should be selected");
    }

    private static PredictFirstAnalyzer.Diagnosis diagnose(
            List<List<DynamicTraceRecorder.TraceEntry>> fixtures,
            List<Map<Integer,Integer>> answers, PipelineConfig config) {
        int best = -1;
        List<PredictFirstAnalyzer.Mutant> matches = new ArrayList<PredictFirstAnalyzer.Mutant>();
        for (PredictFirstAnalyzer.Mutant mutant : PredictFirstAnalyzer.Mutant.values()) {
            int score = 0;
            for (int i = 0; i < fixtures.size(); i++) {
                List<PredictFirstAnalyzer.InstructionPrediction> expected =
                        PredictFirstAnalyzer.predict(fixtures.get(i), config, mutant);
                for (PredictFirstAnalyzer.InstructionPrediction p : expected) {
                    Integer answer = answers.get(i).get(Integer.valueOf(p.instructionIndex));
                    if (answer != null && answer.intValue() == p.stallCycles) score++;
                }
            }
            if (score > best) { best = score; matches.clear(); }
            if (score == best) matches.add(mutant);
        }
        return new PredictFirstAnalyzer.Diagnosis(matches, best, 0);
    }

    private static List<Map<Integer,Integer>> ignored() { return null; }

    private static void testCorrectStudentHasNoDiagnosis(
            List<DynamicTraceRecorder.TraceEntry> trace, PipelineConfig config) {
        PredictFirstAnalyzer.Diagnosis diagnosis = PredictFirstAnalyzer.diagnose(trace, config, truth(trace, config));
        check(diagnosis.bestMatches.isEmpty(), "fully correct student should have no mutant");
        check("No misconception detected.".equals(diagnosis.feedback), "correct-student feedback");
    }

    private static void testTiedMutantsAreAmbiguous(
            List<DynamicTraceRecorder.TraceEntry> trace, PipelineConfig config) {
        PredictFirstAnalyzer.Diagnosis diagnosis = PredictFirstAnalyzer.diagnose(
                trace, config, Collections.<Integer,Integer>emptyMap());
        check(diagnosis.bestMatches.size() > 1, "empty answers should leave tied mutants");
        check(diagnosis.feedback.startsWith("Ambiguous:"), "tied-mutant feedback");
    }

    private static void testIndistinguishableProgramIsReported(
            List<DynamicTraceRecorder.TraceEntry> trace, PipelineConfig config) {
        List<DynamicTraceRecorder.TraceEntry> inert = new ArrayList<DynamicTraceRecorder.TraceEntry>();
        inert.add(trace.get(2));
        PredictFirstAnalyzer.Diagnosis diagnosis = PredictFirstAnalyzer.diagnose(
                inert, config, Collections.<Integer,Integer>emptyMap());
        check(diagnosis.bestMatches.isEmpty(), "inert program should have no discriminating mutant");
        check(diagnosis.feedback.contains("cannot discriminate"), "indistinguishable-program feedback");
    }

    private static Map<Integer,Integer> truth(List<DynamicTraceRecorder.TraceEntry> trace,
                                               PipelineConfig config) {
        PipelineSchedule schedule = PipelineSchedule.build(
                DynamicTraceRecorder.TraceResult.synthetic(trace), config);
        Map<Integer,Integer> result = new LinkedHashMap<Integer,Integer>();
        for (int i = 0; i < trace.size(); i++) result.put(Integer.valueOf(i), Integer.valueOf(0));
        for (int cycle = 0; cycle < schedule.totalCycles(); cycle++) {
            for (int stageIndex = 0; stageIndex < 5; stageIndex++) {
                PipelineSchedule.Cell cell = schedule.cell(cycle, PipelineStage.values()[stageIndex]);
                if (cell.cause != null && cell.consumerIndex >= 0) {
                    Integer key = Integer.valueOf(cell.consumerIndex);
                    result.put(key, Integer.valueOf(result.get(key).intValue() + 1));
                }
            }
        }
        return result;
    }

    private static List<List<DynamicTraceRecorder.TraceEntry>> fixtures() {
        List<List<DynamicTraceRecorder.TraceEntry>> fixtures = new ArrayList<List<DynamicTraceRecorder.TraceEntry>>();
        fixtures.add(trace(entry(0, "lw", new int[] {1, 0, 2}, false), entry(1, "add", new int[] {3, 1, 4}, false), entry(2, "sw", new int[] {3, 0, 2}, false)));
        fixtures.add(trace(entry(0, "add", new int[] {1, 2, 3}, false), entry(1, "add", new int[] {4, 1, 5}, false), entry(2, "nop", new int[] {0, 0, 0}, false)));
        fixtures.add(trace(entry(0, "beq", new int[] {1, 1, 1}, true), entry(1, "nop", new int[] {0, 0, 0}, false), entry(2, "nop", new int[] {0, 0, 0}, false)));
        fixtures.add(trace(entry(0, "mult", new int[] {1, 2, 0}, false), entry(1, "mflo", new int[] {3, 0, 0}, false), entry(2, "nop", new int[] {0, 0, 0}, false)));
        // distance-3 RAW: the only pattern where same-cycle register-file timing matters
        fixtures.add(trace(entry(0, "add", new int[] {1, 2, 3}, false), entry(1, "nop", new int[] {0, 0, 0}, false),
                entry(2, "nop", new int[] {0, 0, 0}, false), entry(3, "add", new int[] {4, 1, 5}, false)));
        // HI/LO with a one-instruction gap: stalls on EX/MEM-only and no-forwarding machines
        fixtures.add(trace(entry(0, "mult", new int[] {1, 2, 0}, false), entry(1, "nop", new int[] {0, 0, 0}, false),
                entry(2, "mflo", new int[] {3, 0, 0}, false), entry(3, "nop", new int[] {0, 0, 0}, false)));
        return fixtures;
    }

    private static Map<Integer,Integer> predictionMap(List<DynamicTraceRecorder.TraceEntry> trace,
                                                       PipelineConfig config, PredictFirstAnalyzer.Mutant mutant) {
        Map<Integer,Integer> result = new LinkedHashMap<Integer,Integer>();
        for (PredictFirstAnalyzer.InstructionPrediction p : PredictFirstAnalyzer.predict(trace, config, mutant))
            result.put(Integer.valueOf(p.instructionIndex), Integer.valueOf(p.stallCycles));
        return result;
    }
    private static List<DynamicTraceRecorder.TraceEntry> trace(DynamicTraceRecorder.TraceEntry... entries) {
        return new ArrayList<DynamicTraceRecorder.TraceEntry>(Arrays.asList(entries));
    }
    private static DynamicTraceRecorder.TraceEntry entry(int index, String name, int[] operands, boolean taken) {
        ProgramStatement statement = instruction(name, BASE + index * 4, operands);
        return DynamicTraceRecorder.TraceEntry.synthetic(index + 1, BASE + index * 4, statement,
                false, (name.equals("beq")) ? Boolean.valueOf(taken) : null, null);
    }
    private static ProgramStatement instruction(String name, int pc, int[] operands) {
        BasicInstruction instruction = (BasicInstruction) Globals.instructionSet.matchOperator(name).get(0);
        String mask = instruction.getOperationMask(); int binary = 0; int[] seen = new int[3];
        for (int position = 0; position < mask.length(); position++) {
            char bit = mask.charAt(position); int value;
            if (bit == '0' || bit == '1') value = bit - '0';
            else { int operand = bit == 'f' ? 0 : bit == 's' ? 1 : 2; int width = 0;
                for (int j = position; j < mask.length() && mask.charAt(j) == bit; j++) width++;
                value = (operands[operand] >> (width - seen[operand]++ - 1)) & 1; }
            if (value != 0) binary |= 1 << (31 - position);
        }
        return new ProgramStatement(binary, pc);
    }
    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
}
