package mars.simulator.pipeline;

import mars.MIPSprogram;
import mars.ProgramStatement;
import java.util.*;

/**
 * Utility entry point for analyzing an assembled MIPS program and producing
 * a pipeline execution report (visualization-only, non-invasive).
 */
/** @deprecated Use {@link ResearchPipelineDialog} and the trace-driven model. */
@Deprecated
public class PipelineAnalyzerTool {

    public static PipelineSimulator.Result analyzeProgram(MIPSprogram prog, boolean forwardingEnabled) {
        if (prog == null) return null;
        ArrayList machine = prog.getMachineList();
        if (machine == null) machine = new ArrayList();
        List<ProgramStatement> stmts = new ArrayList<ProgramStatement>();
        for (Object o : machine) {
            if (o instanceof ProgramStatement) stmts.add((ProgramStatement)o);
        }
        PipelineSimulator sim = new PipelineSimulator(stmts);
        return sim.run(forwardingEnabled);
    }
}
