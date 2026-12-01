package mars.simulator.pipeline;

import mars.ProgramStatement;
import java.util.*;

/**
 * Lightweight pipeline simulator used for visualization and analysis only.
 * It does not execute instructions; it models instruction flow across IF,ID,EX,MEM,WB
 * and detects RAW hazards, counts stalls, and reports forwarding opportunities.
 */
/** @deprecated The trace-driven {@link DynamicTraceRecorder} plus model package supersedes this simulator. */
@Deprecated
public class PipelineSimulator {

    public static class Result {
        public int cycles;
        public int stalls;
        public int forwarded;
        public List<String> cycleSnapshots = new ArrayList<String>();
        public List<ProgramStatement[]> cycleStages = new ArrayList<ProgramStatement[]>();
        public List<List<Hazard>> cycleHazards = new ArrayList<List<Hazard>>();
        public int instructionCount = 0;
        public java.util.List<Integer> stallCycles = new ArrayList<Integer>();
        public double cpi = 0.0;
    }

    public static class Hazard {
        public int fromStage; // producer stage index
        public int toStage;   // consumer stage index
        public int register;  // register number involved
        public boolean forwarded;
        public String type; // e.g., "RAW"
        public Hazard(int fromStage, int toStage, int register, boolean forwarded, String type) {
            this.fromStage = fromStage;
            this.toStage = toStage;
            this.register = register;
            this.forwarded = forwarded;
            this.type = type;
        }
    }

    private List<ProgramStatement> program;

    public PipelineSimulator(List<ProgramStatement> program) {
        this.program = program;
    }

    public Result run(boolean forwardingEnabled) {
        Result r = new Result();
        r.instructionCount = (program==null)?0:program.size();
        ProgramStatement[] stage = new ProgramStatement[5]; // 0:IF,1:ID,2:EX,3:MEM,4:WB
        int fetchIndex = 0;
        boolean stalledThisCycle = false;
        while (fetchIndex < program.size() || !allEmpty(stage)) {
            r.cycles++;
            StringBuilder snap = new StringBuilder();
            snap.append("Cycle ").append(r.cycles).append(": ");
            List<Hazard> hazardsThisCycle = new ArrayList<Hazard>();

            // Determine if ID can move to EX
            boolean idToExAllowed = true;
            if (stage[1] != null) {
                // check hazards with EX and MEM producers
                boolean hazardWithEx = HazardDetector.hasRawHazard(stage[2], stage[1]);
                if (hazardWithEx) {
                    int dest = HazardDetector.getDestinationRegister(stage[2]);
                    boolean canForward = forwardingEnabled && ForwardingUnit.canForwardFromEx(stage[2], stage[1]);
                    hazardsThisCycle.add(new Hazard(2,1,dest, canForward, "RAW"));
                    if (canForward) { r.forwarded++; }
                    else { /** will stall below */ }
                }
                boolean hazardWithMem = HazardDetector.hasRawHazard(stage[3], stage[1]);
                if (hazardWithMem) {
                    int dest = HazardDetector.getDestinationRegister(stage[3]);
                    boolean canForward = forwardingEnabled && ForwardingUnit.canForwardFromMem(stage[3], stage[1]);
                    hazardsThisCycle.add(new Hazard(3,1,dest, canForward, "RAW"));
                    if (canForward) { r.forwarded++; }
                    else { /** stall below */ }
                }
                if (!hazardsThisCycle.isEmpty()) {
                    // if any hazard exists and none can be forwarded, block
                    boolean anyNonForwardable = false;
                    for (Hazard h : hazardsThisCycle) if (!h.forwarded) anyNonForwardable = true;
                    if (anyNonForwardable) idToExAllowed = false;
                }
            }

            if (!idToExAllowed) {
                r.stalls++;
                r.stallCycles.add(r.cycles);
            }

            // Advance pipeline from WB down
            stage[4] = stage[3]; // MEM -> WB
            stage[3] = stage[2]; // EX -> MEM
            stage[2] = idToExAllowed ? stage[1] : null; // ID -> EX if allowed, else bubble
            // ID stage becomes IF (unless we stalled IF due to ID stall)
            if (stage[1] != null && !idToExAllowed) {
                // keep ID the same, do not fetch new instruction into IF
                // so leave stage[0] unchanged until stall resolves
            } else {
                stage[1] = stage[0];
                // fetch next
                if (fetchIndex < program.size()) {
                    stage[0] = program.get(fetchIndex++);
                } else {
                    stage[0] = null;
                }
            }

            // Build snapshot
            for (int i=0;i<5;i++) {
                snap.append(stageName(i)).append("=");
                if (stage[i] == null) snap.append("."); else snap.append(shortInstr(stage[i]));
                if (i<4) snap.append(" |");
            }
            if (!idToExAllowed) snap.append("  [STALL]");
            r.cycleSnapshots.add(snap.toString());
            // store a copy of stage array for visualizer
            ProgramStatement[] copy = new ProgramStatement[5];
            System.arraycopy(stage, 0, copy, 0, 5);
            r.cycleStages.add(copy);
            r.cycleHazards.add(hazardsThisCycle);
        }
        // remove any trailing empty snapshots (artifact from final shift)
        for (;;) {
            int sz = r.cycleStages.size();
            if (sz == 0) break;
            ProgramStatement[] last = r.cycleStages.get(sz-1);
            boolean anyFilled = false;
            for (ProgramStatement p : last) if (p != null) { anyFilled = true; break; }
            if (anyFilled) break;
            // remove last empty cycle
            r.cycleStages.remove(sz-1);
            r.cycleSnapshots.remove(sz-1);
            r.cycleHazards.remove(sz-1);
            // adjust stalls list if it referenced this final cycle
            if (!r.stallCycles.isEmpty() && r.stallCycles.get(r.stallCycles.size()-1) == r.cycles) {
                r.stallCycles.remove(r.stallCycles.size()-1);
            }
            r.cycles--;
        }

        // compute CPI (cycles per instruction)
        if (r.instructionCount > 0) {
            r.cpi = ((double) r.cycles) / ((double) r.instructionCount);
        } else {
            r.cpi = 0.0;
        }
        return r;
    }

    private boolean allEmpty(ProgramStatement[] s) {
        for (ProgramStatement p : s) if (p != null) return false;
        return true;
    }

    private String stageName(int i) {
        switch(i) {
            case 0: return "IF";
            case 1: return "ID";
            case 2: return "EX";
            case 3: return "MEM";
            case 4: return "WB";
        }
        return "?";
    }

    private String shortInstr(ProgramStatement s) {
        String ba = s.getPrintableBasicAssemblyStatement();
        if (ba.length() > 24) return ba.substring(0,24);
        return ba;
    }
}
