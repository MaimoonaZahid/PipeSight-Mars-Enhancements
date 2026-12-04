package test.pipeline;

import java.io.File;
import java.io.FileWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import mars.Globals;
import mars.MIPSprogram;
import mars.simulator.pipeline.DynamicTraceRecorder;
import mars.simulator.pipeline.model.PipelineConfig;
import mars.simulator.pipeline.model.ReorderingAdvisor;

/**
 * Soundness fuzz: for random straight-line blocks with dense register AND memory aliasing, every
 * reordering the advisor proposes must leave the final machine state identical when both versions
 * are executed in MARS, and must never be slower than the original.
 */
public class ReorderingAdvisorFuzzTest {
    public static void main(String[] args) throws Exception {
        Globals.initialize(false);
        int programs = Integer.getInteger("fuzz.programs", 150);
        Random rnd = new Random(Long.getLong("fuzz.seed", 7L));
        int improved = 0, checked = 0;
        for (int p = 0; p < programs; p++) {
            List<String> ops = new ArrayList<String>();
            ops.add("lui $s0, 4097");
            int len = 4 + rnd.nextInt(9);
            for (int i = 0; i < len; i++) ops.add(op(rnd));
            String original = source(ops, null);
            DynamicTraceRecorder.TraceResult tr = record(original);
            int blockLen = tr.entries.size() - 2;       // drop the exit sequence
            List<DynamicTraceRecorder.TraceEntry> block = new ArrayList<DynamicTraceRecorder.TraceEntry>(tr.entries.subList(1, blockLen));
            for (PipelineConfig.ForwardingMode f : PipelineConfig.ForwardingMode.values()) {
                PipelineConfig cfg = new PipelineConfig(f, true, PipelineConfig.BranchResolutionStage.EX,
                        PipelineConfig.BranchPolicy.STALL, false, 16);
                ReorderingAdvisor.Result r = ReorderingAdvisor.suggest(block, cfg);
                checked++;
                if (!r.improved) continue;
                improved++;
                List<String> reordered = new ArrayList<String>();
                reordered.add(ops.get(0));
                for (DynamicTraceRecorder.TraceEntry e : r.candidate) reordered.add(ops.get(1 + ((e.pc - 0x00400000) >> 2) - 1));
                String candidate = source(reordered, null);
                ReorderingAdvisor.VerificationResult v = ReorderingAdvisor.verifySources(write(original), write(candidate), 10000);
                if (!v.equivalent || r.candidateCycles >= r.originalCycles)
                    throw new AssertionError("UNSAFE/NON-IMPROVING reorder under " + f + ": " + v.message
                            + " cycles " + r.originalCycles + "->" + r.candidateCycles + "\nORIGINAL\n" + original + "\nCANDIDATE\n" + candidate);
            }
        }
        System.out.println("ReorderingAdvisorFuzzTest: PASS (" + checked + " block/config pairs, " + improved
                + " reorderings proposed, all equivalent and strictly faster)");
    }

    static int[] pool = {8, 9, 10, 11};
    static String r(Random rnd) { return "$" + pool[rnd.nextInt(pool.length)]; }
    public static String op(Random rnd) {
        int off = 4 * rnd.nextInt(3);                    // few distinct words: heavy memory aliasing
        switch (rnd.nextInt(8)) {
            case 0: case 1: return "addu " + r(rnd) + ", " + r(rnd) + ", " + r(rnd);
            case 2: return "addiu " + r(rnd) + ", " + r(rnd) + ", " + rnd.nextInt(9);
            case 3: case 4: return "lw " + r(rnd) + ", " + off + "($s0)";
            case 5: return "sw " + r(rnd) + ", " + off + "($s0)";
            case 6: return "mult " + r(rnd) + ", " + r(rnd);
            default: return (rnd.nextBoolean() ? "mflo " : "mfhi ") + r(rnd);
        }
    }
    public static String source(List<String> ops, Object unused) {
        StringBuilder sb = new StringBuilder(".data\nbuf: .word 5,6,7,8\n.text\nmain:\n");
        for (String o : ops) sb.append("  ").append(o).append("\n");
        sb.append("  addiu $v0, $zero, 10\n  syscall\n");
        return sb.toString();
    }
    static File write(String asm) throws Exception {
        File f = File.createTempFile("fuzz", ".asm"); f.deleteOnExit();
        FileWriter w = new FileWriter(f); w.write(asm); w.close(); return f;
    }
    public static DynamicTraceRecorder.TraceResult record(String asm) throws Exception {
        Globals.getSettings().setDelayedBranchingEnabledNonPersistent(false);
        MIPSprogram p = new MIPSprogram();
        p.readSource(write(asm).getPath());
        p.tokenize();
        ArrayList<MIPSprogram> l = new ArrayList<MIPSprogram>(); l.add(p);
        p.assemble(l, true);
        return new DynamicTraceRecorder(10000).record(p);
    }
}
