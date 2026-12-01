package test.pipeline;

import java.io.File;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import mars.simulator.pipeline.StudyLogger;
import mars.simulator.pipeline.model.PipelineConfig;
import mars.simulator.pipeline.model.PredictFirstAnalyzer;

/** Verifies the opt-in logger produces one local JSONL record with the consent fields. */
public final class StudyLoggerTest {
    public static void main(String[] args) throws Exception {
        StudyLogger logger = new StudyLogger();
        Map<Integer,Integer> predictions = new HashMap<Integer,Integer>(); predictions.put(0, 1);
        Map<Integer,Integer> truth = new HashMap<Integer,Integer>(); truth.put(0, 0);
        PredictFirstAnalyzer.Diagnosis diagnosis = new PredictFirstAnalyzer.Diagnosis(
                Arrays.asList(PredictFirstAnalyzer.Mutant.FORWARDS_LOAD_FROM_EX), 0, 1);
        logger.record("fixture-load-use", predictions, truth, 125L, diagnosis, PipelineConfig.defaults());
        check(logger.lines().size() == 1, "one JSONL record retained");
        File file = File.createTempFile("pipeline-study-", ".jsonl"); file.deleteOnExit();
        logger.exportTo(file);
        List<String> lines = Files.readAllLines(file.toPath(), Charset.forName("UTF-8"));
        check(lines.size() == 1, "one exported line");
        String line = lines.get(0);
        check(line.contains("anonymousSessionId") && line.contains("exerciseId")
                && line.contains("predictions") && line.contains("truth")
                && line.contains("timeTakenMs") && line.contains("diagnosedMisconception")
                && line.contains("config"), "all consent fields are present");
        System.out.println("StudyLoggerTest: PASS");
    }
    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
}
