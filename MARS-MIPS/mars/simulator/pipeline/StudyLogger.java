package mars.simulator.pipeline;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import mars.simulator.pipeline.model.HazardExplanation;
import mars.simulator.pipeline.model.PipelineConfig;
import mars.simulator.pipeline.model.PredictFirstAnalyzer;
import mars.simulator.pipeline.model.PipelineSchedule;

/** Opt-in, local-only JSON Lines study logger. It performs no network I/O. */
public final class StudyLogger {
    private final String sessionId = java.util.UUID.randomUUID().toString();
    private final List<String> lines = new ArrayList<String>();

    public String sessionId() { return sessionId; }
    public List<String> lines() { return Collections.unmodifiableList(new ArrayList<String>(lines)); }

    public void record(String exerciseId, Map<Integer,Integer> predictions,
                       Map<Integer,Integer> truth, long timeTakenMs,
                       PredictFirstAnalyzer.Diagnosis diagnosis, PipelineConfig config) {
        record(exerciseId, predictions, truth, timeTakenMs, diagnosis, config, null);
    }

    public void record(String exerciseId, Map<Integer,Integer> predictions,
                       Map<Integer,Integer> truth, long timeTakenMs,
                       PredictFirstAnalyzer.Diagnosis diagnosis, PipelineConfig config,
                       List<HazardExplanation> explanations) {
        StringBuilder json = new StringBuilder();
        json.append("{\"anonymousSessionId\":").append(q(sessionId));
        json.append(",\"exerciseId\":").append(q(exerciseId == null ? "" : exerciseId));
        json.append(",\"predictions\":").append(map(predictions));
        json.append(",\"truth\":").append(map(truth));
        json.append(",\"timeTakenMs\":").append(Math.max(0L, timeTakenMs));
        json.append(",\"diagnosedMisconception\":").append(diagnosis == null ? "[]" : mutants(diagnosis));
        json.append(",\"config\":").append(config(config));
        if (explanations != null && !explanations.isEmpty()) {
            json.append(",\"explanations\":[");
            for (int i = 0; i < explanations.size(); i++) {
                if (i > 0) json.append(',');
                json.append(explanations.get(i).toJson());
            }
            json.append("]");
        }
        json.append("}");
        lines.add(json.toString());
    }

    /** Appends one JSONL record per hazard explanation. */
    public void recordHazard(HazardExplanation explanation) {
        if (explanation != null) {
            lines.add(explanation.toJson());
        }
    }

    /** Appends each hazard explanation as an individual JSON object line in the JSONL export. */
    public void recordHazards(List<HazardExplanation> explanations) {
        if (explanations != null) {
            for (HazardExplanation exp : explanations) {
                recordHazard(exp);
            }
        }
    }

    public void exportTo(File file) throws java.io.IOException {
        if (file == null) throw new IllegalArgumentException("file is required");
        File parent = file.getAbsoluteFile().getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs())
            throw new java.io.IOException("Could not create " + parent);
        Writer writer = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(file), Charset.forName("UTF-8")));
        try {
            for (String line : lines) { writer.write(line); writer.write("\r\n"); }
        } finally { writer.close(); }
    }

    private static String mutants(PredictFirstAnalyzer.Diagnosis diagnosis) {
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < diagnosis.bestMatches.size(); i++) {
            if (i > 0) out.append(',');
            out.append(q(diagnosis.bestMatches.get(i).name()));
        }
        return out.append(']').toString();
    }
    private static String map(Map<Integer,Integer> values) {
        StringBuilder out = new StringBuilder("{");
        if (values != null) {
            boolean first = true;
            for (Map.Entry<Integer,Integer> entry : values.entrySet()) {
                if (!first) out.append(','); first = false;
                out.append(q(String.valueOf(entry.getKey()))).append(':').append(entry.getValue());
            }
        }
        return out.append('}').toString();
    }
    private static String config(PipelineConfig c) {
        if (c == null) return "null";
        return "{\"forwardingMode\":" + q(c.forwardingMode.name())
                + ",\"regFileWritesFirstHalf\":" + c.regFileWritesFirstHalf
                + ",\"branchResolutionStage\":" + q(c.branchResolutionStage.name())
                + ",\"branchPolicy\":" + q(c.branchPolicy.name())
                + ",\"delaySlotEnabled\":" + c.delaySlotEnabled
                + ",\"predictorTableSize\":" + c.predictorTableSize + "}";
    }
    private static String q(String value) {
        String text = value == null ? "" : value;
        return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\r", "\\r").replace("\n", "\\n") + "\"";
    }
}
