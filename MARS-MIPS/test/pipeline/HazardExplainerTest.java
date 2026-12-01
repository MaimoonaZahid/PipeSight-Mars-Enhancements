package test.pipeline;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import mars.Globals;
import mars.MIPSprogram;
import mars.ProgramStatement;
import mars.simulator.pipeline.DynamicTraceRecorder;
import mars.simulator.pipeline.HazardExplainer;
import mars.simulator.pipeline.PipelineSamples;
import mars.simulator.pipeline.ResearchPipelinePane;
import mars.simulator.pipeline.StudyLogger;
import mars.simulator.pipeline.model.HazardExplanation;
import mars.simulator.pipeline.model.PipelineConfig;
import mars.simulator.pipeline.model.PipelineSchedule;
import mars.simulator.pipeline.model.StallCause;

/**
 * Acceptance and unit tests for the "Why" hazard explanation engine.
 */
public class HazardExplainerTest {

    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        Globals.initialize(false);

        testAcceptanceProgramFull();
        testAcceptanceProgramNone();
        testZeroDependenciesProducesZeroExplanations();
        testEveryExplanationStallCountMatchesAnalyzer();
        testJsonSerializationAndStudyLogger();
        testUiIntegration();

        System.out.println("HazardExplainerTest: PASS");
    }

    /**
     * Acceptance Test:
     * Program:
     *   lw  $t0, 0($s0)
     *   add $t1, $t0, $t2
     *   sub $t3, $t1, $t4
     *   beq $t3, $zero, END
     * Under FULL forwarding:
     *   - a LOAD_USE explanation with 1 stall mentioning `lw` and `add`
     *   - no RAW explanation for `sub`
     *   - stall count in explanation equals analyzer's count for that hazard
     */
    private static void testAcceptanceProgramFull() throws Exception {
        DynamicTraceRecorder.TraceResult trace = assembleSynthetic("acceptance_hazard.asm");
        PipelineConfig config = new PipelineConfig(PipelineConfig.ForwardingMode.FULL, true,
                PipelineConfig.BranchResolutionStage.EX, PipelineConfig.BranchPolicy.PREDICT_NOT_TAKEN, false, 64);
        PipelineSchedule schedule = PipelineSchedule.build(trace, config);

        List<HazardExplanation> exps = HazardExplainer.explain(trace, schedule, config);

        check(exps.size() == 1, "FULL: exactly 1 explanation expected, got " + exps.size());
        HazardExplanation loadUse = exps.get(0);
        check(loadUse.hazardType == StallCause.LOAD_USE, "hazard type should be LOAD_USE");
        check(loadUse.stallCycles == 1, "stall count should be 1");
        check(loadUse.stallCycles == schedule.statistics().cyclesLostByCause.get(StallCause.LOAD_USE),
                "stall count must equal analyzer's LOAD_USE count");

        // Verify summary mentions lw and add
        String summary = loadUse.summary.toLowerCase();
        check(summary.contains("lw") && summary.contains("add"),
                "summary should mention both 'lw' and 'add': " + loadUse.summary);
        check(loadUse.producerInstruction != null && loadUse.producerInstruction.toLowerCase().contains("lw"),
                "producer instruction should mention lw: " + loadUse.producerInstruction);
        check(loadUse.consumerInstruction != null && loadUse.consumerInstruction.toLowerCase().contains("add"),
                "consumer instruction should mention add: " + loadUse.consumerInstruction);
        check(loadUse.register != null && loadUse.register.contains("t0"),
                "register should be $t0: " + loadUse.register);

        // Verify NO RAW explanation for sub
        for (HazardExplanation exp : exps) {
            check(exp.hazardType != StallCause.RAW_NO_FORWARD, "no RAW explanation should exist under FULL");
            if (exp.consumerInstruction != null) {
                check(!exp.consumerInstruction.toLowerCase().contains("sub"), "no explanation for sub under FULL");
            }
        }
    }

    /**
     * Acceptance Test:
     * Under NONE forwarding:
     *   - RAW_NO_FORWARD explanations whose stall counts match the analyzer's totals.
     *   - Every explanation's stall count equals the analyzer's count for that hazard.
     */
    private static void testAcceptanceProgramNone() throws Exception {
        DynamicTraceRecorder.TraceResult trace = assembleSynthetic("acceptance_hazard.asm");
        PipelineConfig config = new PipelineConfig(PipelineConfig.ForwardingMode.NONE, true,
                PipelineConfig.BranchResolutionStage.EX, PipelineConfig.BranchPolicy.PREDICT_NOT_TAKEN, false, 64);
        PipelineSchedule schedule = PipelineSchedule.build(trace, config);

        List<HazardExplanation> exps = HazardExplainer.explain(trace, schedule, config);

        check(!exps.isEmpty(), "NONE: should have RAW explanations");
        int sumStalls = 0;
        for (HazardExplanation exp : exps) {
            check(exp.hazardType == StallCause.RAW_NO_FORWARD, "all hazards should be RAW_NO_FORWARD");
            check(exp.stallCycles > 0, "stall cycles must be positive");
            check(exp.producerInstruction != null && !exp.producerInstruction.isEmpty(), "producer must be present");
            check(exp.consumerInstruction != null && !exp.consumerInstruction.isEmpty(), "consumer must be present");
            check(exp.register != null && !exp.register.isEmpty(), "register must be present");
            check(exp.summary.contains("forwarding OFF"), "summary should explain forwarding is OFF");
            sumStalls += exp.stallCycles;
        }

        int analyzerRawStalls = schedule.statistics().cyclesLostByCause.get(StallCause.RAW_NO_FORWARD).intValue();
        check(sumStalls == analyzerRawStalls,
                "sum of explanation stall cycles (" + sumStalls + ") must equal analyzer RAW total (" + analyzerRawStalls + ")");
    }

    /**
     * Acceptance Test:
     * A program with no dependencies produces zero explanations.
     */
    private static void testZeroDependenciesProducesZeroExplanations() throws Exception {
        // straight_line.asm has independent instructions
        DynamicTraceRecorder.TraceResult trace = assembleSynthetic("straight_line.asm");
        PipelineConfig config = new PipelineConfig(PipelineConfig.ForwardingMode.FULL, true,
                PipelineConfig.BranchResolutionStage.EX, PipelineConfig.BranchPolicy.PREDICT_NOT_TAKEN, false, 64);
        PipelineSchedule schedule = PipelineSchedule.build(trace, config);

        List<HazardExplanation> exps = HazardExplainer.explain(trace, schedule, config);
        check(exps.isEmpty(), "clean straight-line program should produce 0 explanations, got " + exps.size());

        // Also test the bundled Hazard-free baseline sample
        for (PipelineSamples.Sample sample : PipelineSamples.all()) {
            if ("Hazard-free baseline".equals(sample.name)) {
                MIPSprogram prog = PipelineSamples.assemble(sample);
                DynamicTraceRecorder.TraceResult sampleTrace = new DynamicTraceRecorder(1000).record(prog);
                PipelineSchedule sampleSchedule = PipelineSchedule.build(sampleTrace, config);
                List<HazardExplanation> sampleExps = HazardExplainer.explain(sampleTrace, sampleSchedule, config);
                check(sampleExps.isEmpty(), "Hazard-free baseline sample must produce 0 explanations, got " + sampleExps.size());
            }
        }
    }

    /**
     * Acceptance Test:
     * Across all teaching samples, every explanation's stall count equals the analyzer's count.
     */
    private static void testEveryExplanationStallCountMatchesAnalyzer() throws Exception {
        for (PipelineSamples.Sample sample : PipelineSamples.all()) {
            MIPSprogram prog = PipelineSamples.assemble(sample);
            DynamicTraceRecorder.TraceResult trace = new DynamicTraceRecorder(5000).record(prog);
            if (trace.entries.isEmpty() || !trace.completed) continue;

            for (PipelineConfig.ForwardingMode mode : new PipelineConfig.ForwardingMode[]{
                    PipelineConfig.ForwardingMode.FULL, PipelineConfig.ForwardingMode.NONE}) {
                PipelineConfig config = new PipelineConfig(mode, true,
                        PipelineConfig.BranchResolutionStage.EX, PipelineConfig.BranchPolicy.PREDICT_NOT_TAKEN, false, 64);
                PipelineSchedule schedule = PipelineSchedule.build(trace, config);
                List<HazardExplanation> exps = HazardExplainer.explain(trace, schedule, config);

                Map<StallCause, Integer> explanationSums = new EnumMap<StallCause, Integer>(StallCause.class);
                for (StallCause cause : StallCause.values()) explanationSums.put(cause, 0);

                for (HazardExplanation exp : exps) {
                    int lost = exp.flushedCycles > 0 ? exp.flushedCycles : exp.stallCycles;
                    explanationSums.put(exp.hazardType, explanationSums.get(exp.hazardType) + lost);
                    check(!exp.summary.isEmpty(), "summary must not be empty");
                    check(!exp.detail.isEmpty(), "detail must not be empty");
                    check(!exp.fixHint.isEmpty(), "fixHint must not be empty");
                }

                for (StallCause cause : StallCause.values()) {
                    int expected = schedule.statistics().cyclesLostByCause.get(cause).intValue();
                    int actual = explanationSums.get(cause).intValue();
                    check(actual == expected, sample.name + " (" + mode + "): " + cause
                            + " explanation sum (" + actual + ") must equal analyzer stats (" + expected + ")");
                }
            }
        }
    }

    /**
     * Verification of JSON serialization, StudyLogger integration, and individual hazard JSONL records.
     */
    private static void testJsonSerializationAndStudyLogger() throws Exception {
        DynamicTraceRecorder.TraceResult trace = assembleSynthetic("acceptance_hazard.asm");
        PipelineConfig config = PipelineConfig.defaults();
        PipelineSchedule schedule = PipelineSchedule.build(trace, config);
        List<HazardExplanation> exps = HazardExplainer.explain(trace, schedule, config);
        check(!exps.isEmpty(), "should have explanations for acceptance hazard");

        HazardExplanation exp = exps.get(0);
        String json = exp.toJson();
        check(json.contains("\"hazardType\":\"LOAD_USE\""), "json should have hazardType");
        check(json.contains("\"producerInstruction\":"), "json should have producerInstruction");
        check(json.contains("\"consumerInstruction\":"), "json should have consumerInstruction");
        check(json.contains("\"register\":"), "json should have register");
        check(json.contains("\"producerReadyStage\":\"end of MEM\""), "json should have producerReadyStage");
        check(json.contains("\"consumerNeedStage\":\"start of EX\""), "json should have consumerNeedStage");
        check(json.contains("\"stallCycles\":1"), "json should have stallCycles");
        check(json.contains("\"summary\":"), "json should have summary");
        check(json.contains("\"detail\":"), "json should have detail");
        check(json.contains("\"fixHint\":"), "json should have fixHint");

        // Test StudyLogger with explanations
        StudyLogger logger = new StudyLogger();
        logger.record("test-exercise", Collections.singletonMap(0, 1), Collections.singletonMap(0, 1),
                500L, null, config, exps);
        logger.recordHazards(exps);

        File file = File.createTempFile("pipeline-study-exp-", ".jsonl");
        file.deleteOnExit();
        logger.exportTo(file);

        List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
        check(lines.size() >= 2, "should have session line and hazard lines");
        check(lines.get(0).contains("\"explanations\":["), "session line should contain explanations array");
        check(lines.get(1).contains("\"hazardType\":"), "hazard line should be valid JSON object");
    }

    /**
     * Integration test for ResearchPipelinePane UI integration.
     */
    private static void testUiIntegration() throws Exception {
        ResearchPipelinePane pane = new ResearchPipelinePane();
        DynamicTraceRecorder.TraceResult trace = assembleSynthetic("acceptance_hazard.asm");
        PipelineSchedule schedule = PipelineSchedule.build(trace, pane.getConfig());

        pane.load(trace, schedule);
        List<HazardExplanation> exps = pane.getExplanations();
        // Default policy is STALL, which charges every branch (taken or not):
        // the load-use stall plus the beq's control penalty.
        check(exps.size() == 2, "pane should have load-use + control explanations, got " + exps.size());
        check(exps.get(0).hazardType == StallCause.LOAD_USE, "pane explanation type");
        check(exps.get(1).hazardType == StallCause.CONTROL_FLUSH, "STALL policy must charge the branch");

        pane.reset();
        check(pane.getExplanations().isEmpty(), "reset should clear explanations");
    }

    private static DynamicTraceRecorder.TraceResult assembleSynthetic(String fixtureName) throws Exception {
        File file = new File("MARS-MIPS/test/fixtures/" + fixtureName);
        MIPSprogram program = new MIPSprogram();
        program.readSource(file.getPath());
        program.tokenize();
        ArrayList<MIPSprogram> programs = new ArrayList<MIPSprogram>();
        programs.add(program);
        program.assemble(programs, true);

        ArrayList<ProgramStatement> parsed = program.getParsedList();
        List<DynamicTraceRecorder.TraceEntry> entries = new ArrayList<DynamicTraceRecorder.TraceEntry>();
        for (int i = 0; i < parsed.size(); i++) {
            ProgramStatement stmt = parsed.get(i);
            entries.add(DynamicTraceRecorder.TraceEntry.synthetic(i + 1, stmt.getAddress(), stmt, false, false, null));
        }
        return DynamicTraceRecorder.TraceResult.synthetic(entries);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}

