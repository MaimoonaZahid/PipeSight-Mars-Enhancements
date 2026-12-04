package test.pipeline;

import java.io.File;
import java.io.FileWriter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import mars.Globals;
import mars.MIPSprogram;
import mars.simulator.pipeline.DynamicTraceRecorder;
import mars.simulator.pipeline.model.PipelineConfig;
import mars.simulator.pipeline.model.PredictFirstAnalyzer;
import mars.simulator.pipeline.model.PredictFirstAnalyzer.Mutant;

/**
 * A misconception mutant must change exactly one assumption of the machine the student is
 * configured for. These tests run each mutant against non-default base configurations, where an
 * earlier implementation silently substituted "no forwarding" and so could not diagnose it.
 */
public class PredictFirstMutantValidityTest {
    public static void main(String[] args) throws Exception {
        Globals.initialize(false);
        // HI/LO forgotten on a machine that only forwards from EX/MEM: mult, gap, mflo.
        String hilo = ".text\nmain: li $t0,3\n li $t1,4\n mult $t0,$t1\n nop\n mflo $t2\n addu $t3,$t2,$t2\n li $v0,10\n syscall\n";
        PipelineConfig exMem = new PipelineConfig(PipelineConfig.ForwardingMode.EX_MEM_ONLY, true,
                PipelineConfig.BranchResolutionStage.EX, PipelineConfig.BranchPolicy.PREDICT_NOT_TAKEN, false, 64);
        expectDiagnosed(hilo, exMem, Mutant.FORGETS_HI_LO);

        // Same-cycle register-file write ignored on a machine WITH full forwarding.
        String rf = ".text\nmain: li $t0,3\n addu $t1,$t0,$t0\n nop\n nop\n addu $t2,$t1,$t1\n li $v0,10\n syscall\n";
        PipelineConfig full = new PipelineConfig(PipelineConfig.ForwardingMode.FULL, true,
                PipelineConfig.BranchResolutionStage.EX, PipelineConfig.BranchPolicy.PREDICT_NOT_TAKEN, false, 64);
        expectDiagnosed(rf, full, Mutant.IGNORES_SAME_CYCLE_RF_WRITE);

        // NO_FORWARDING must keep the configured register-file timing.
        String nf = ".text\nmain: li $t0,3\n addu $t1,$t0,$t0\n addu $t2,$t1,$t1\n li $v0,10\n syscall\n";
        expectDiagnosed(nf, full, Mutant.NO_FORWARDING);
        System.out.println("PredictFirstMutantValidityTest: PASS");
    }

    static void expectDiagnosed(String asm, PipelineConfig config, Mutant mutant) throws Exception {
        List<DynamicTraceRecorder.TraceEntry> trace = record(asm).entries;
        Map<Integer, Integer> answers = new LinkedHashMap<Integer, Integer>();
        List<PredictFirstAnalyzer.InstructionPrediction> predicted = PredictFirstAnalyzer.predict(trace, config, mutant);
        for (PredictFirstAnalyzer.InstructionPrediction p : predicted) answers.put(p.instructionIndex, p.stallCycles);
        PredictFirstAnalyzer.Diagnosis d = PredictFirstAnalyzer.diagnose(trace, config, answers);
        if (!d.bestMatches.contains(mutant))
            throw new AssertionError(mutant + " under " + config.forwardingMode + " was diagnosed as " + d.bestMatches);
    }

    static DynamicTraceRecorder.TraceResult record(String asm) throws Exception {
        Globals.getSettings().setDelayedBranchingEnabledNonPersistent(false);
        File f = File.createTempFile("mut", ".asm");
        f.deleteOnExit();
        FileWriter w = new FileWriter(f); w.write(asm); w.close();
        MIPSprogram p = new MIPSprogram();
        p.readSource(f.getPath());
        p.tokenize();
        ArrayList<MIPSprogram> l = new ArrayList<MIPSprogram>();
        l.add(p);
        p.assemble(l, true);
        return new DynamicTraceRecorder(10000).record(p);
    }
}
