package test.pipeline;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import mars.Globals;
import mars.MIPSprogram;
import mars.ProgramStatement;
import mars.simulator.pipeline.DynamicTraceRecorder;
import mars.simulator.pipeline.model.PipelineConfig;
import mars.simulator.pipeline.model.ReorderingAdvisor;

/** Tests dependency legality and the load-use improvement search. */
public class ReorderingAdvisorTest {
    public static void main(String[] args) throws Exception {
        Globals.initialize(false);
        List<DynamicTraceRecorder.TraceEntry> block = block("reorder_load_use.asm", 4);
        PipelineConfig config = new PipelineConfig(PipelineConfig.ForwardingMode.FULL, true,
                PipelineConfig.BranchResolutionStage.EX, PipelineConfig.BranchPolicy.STALL, false, 16);
        ReorderingAdvisor.Result result = ReorderingAdvisor.suggest(block, config);
        check(result.improved, "advisor should remove the load-use stall");
        check(result.candidate.get(0) == block.get(0), "load remains first because of the RAW edge");
        check(result.candidate.get(1) == block.get(2), "independent instruction should fill the gap");
        check(ReorderingAdvisor.isValidImprovement(block, result.candidate, config),
                "generated candidate must pass the public validator");

        List<DynamicTraceRecorder.TraceEntry> alias = block("store_load_alias.asm", 2);
        // Same base and offset: the conservative memory edge rejects the tempting swap.
        List<DynamicTraceRecorder.TraceEntry> tempting = Arrays.asList(alias.get(1), alias.get(0));
        check(!ReorderingAdvisor.isValidImprovement(alias, tempting, config),
                "store/load alias swap must be rejected");

        List<DynamicTraceRecorder.TraceEntry> chain = Arrays.asList(block.get(0), block.get(1));
        check(!ReorderingAdvisor.suggest(chain, config).improved, "a two-instruction dependency has no legal improvement");
        System.out.println("ReorderingAdvisorTest: PASS");
    }

    private static List<DynamicTraceRecorder.TraceEntry> block(String name, int count) throws Exception {
        MIPSprogram p = new MIPSprogram();
        p.readSource(new File("MARS-MIPS/test/fixtures/" + name).getPath());
        p.tokenize(); ArrayList programs = new ArrayList(); programs.add(p); p.assemble(programs, true);
        ArrayList machine = p.getMachineList();
        List<DynamicTraceRecorder.TraceEntry> result = new ArrayList<DynamicTraceRecorder.TraceEntry>();
        for (int i=0; i<count; i++) {
            ProgramStatement s = (ProgramStatement) machine.get(i);
            result.add(DynamicTraceRecorder.TraceEntry.synthetic(i + 1, s.getAddress(), s, false, null, null));
        }
        return result;
    }
    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
}
