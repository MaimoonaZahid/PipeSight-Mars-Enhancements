package mars.simulator.pipeline.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Observable;
import java.util.Observer;

import mars.Globals;
import mars.MIPSprogram;
import mars.ProcessingException;
import mars.mips.hardware.AccessNotice;
import mars.mips.hardware.Coprocessor0;
import mars.mips.hardware.Coprocessor1;
import mars.mips.hardware.Memory;
import mars.mips.hardware.MemoryAccessNotice;
import mars.mips.hardware.RegisterFile;
import mars.simulator.pipeline.DynamicTraceRecorder;
import mars.simulator.pipeline.InstructionInfo;

/** Dependency-aware, trace-driven instruction reordering advisor. */
public final class ReorderingAdvisor {
    private ReorderingAdvisor() { }

    public enum EdgeKind { RAW, WAR, WAW, MEMORY, BARRIER }

    public static final class DependencyEdge {
        public final int from;
        public final int to;
        public final EdgeKind kind;
        public final int register;
        DependencyEdge(int from, int to, EdgeKind kind, int register) {
            this.from = from; this.to = to; this.kind = kind; this.register = register;
        }
    }

    /** A graph for one basic block. Memory edges implement the documented conservative rule. */
    public static final class DependencyGraph {
        public final List<DynamicTraceRecorder.TraceEntry> instructions;
        public final List<DependencyEdge> edges;
        private final Map<Integer, Set<Integer>> successors = new HashMap<Integer, Set<Integer>>();

        private DependencyGraph(List<DynamicTraceRecorder.TraceEntry> instructions,
                                List<DependencyEdge> edges) {
            this.instructions = Collections.unmodifiableList(new ArrayList<DynamicTraceRecorder.TraceEntry>(instructions));
            this.edges = Collections.unmodifiableList(new ArrayList<DependencyEdge>(edges));
            for (DependencyEdge edge : edges) {
                Set<Integer> set = successors.get(Integer.valueOf(edge.from));
                if (set == null) { set = new HashSet<Integer>(); successors.put(Integer.valueOf(edge.from), set); }
                set.add(Integer.valueOf(edge.to));
            }
        }
        boolean precedes(int from, int to) {
            Set<Integer> set = successors.get(Integer.valueOf(from));
            return set != null && set.contains(Integer.valueOf(to));
        }
    }

    public static class Result {
        public final List<DynamicTraceRecorder.TraceEntry> original;
        public final List<DynamicTraceRecorder.TraceEntry> candidate;
        public final DependencyGraph graph;
        public final boolean improved;
        public final boolean verified;
        public final String verificationMessage;
        public final int originalCycles;
        public final int candidateCycles;
        public final double originalCpi;
        public final double candidateCpi;
        public final Map<StallCause, Integer> stallsRemoved;

        Result(List<DynamicTraceRecorder.TraceEntry> original,
               List<DynamicTraceRecorder.TraceEntry> candidate, DependencyGraph graph,
               boolean improved, int originalCycles, int candidateCycles,
               double originalCpi, double candidateCpi, Map<StallCause,Integer> stallsRemoved) {
            this.original = Collections.unmodifiableList(new ArrayList<DynamicTraceRecorder.TraceEntry>(original));
            this.candidate = Collections.unmodifiableList(new ArrayList<DynamicTraceRecorder.TraceEntry>(candidate));
            this.graph = graph; this.improved = improved; this.verified = false;
            this.verificationMessage = "Candidate requires MARS execution verification";
            this.originalCycles = originalCycles; this.candidateCycles = candidateCycles;
            this.originalCpi = originalCpi; this.candidateCpi = candidateCpi;
            this.stallsRemoved = Collections.unmodifiableMap(new EnumMap<StallCause,Integer>(stallsRemoved));
        }
    }

    public static final class VerificationResult {
        public final boolean equivalent;
        public final boolean originalCompleted;
        public final boolean candidateCompleted;
        public final String message;
        VerificationResult(boolean equivalent, boolean originalCompleted, boolean candidateCompleted, String message) {
            this.equivalent = equivalent; this.originalCompleted = originalCompleted;
            this.candidateCompleted = candidateCompleted; this.message = message;
        }
    }

    /** Builds RAW/WAR/WAW and conservative memory dependencies for one block. */
    public static DependencyGraph buildGraph(List<DynamicTraceRecorder.TraceEntry> block) {
        if (block == null) throw new IllegalArgumentException("block is required");
        List<DependencyEdge> edges = new ArrayList<DependencyEdge>();
        for (int i = 0; i < block.size(); i++) {
            InstructionInfo a = InstructionInfo.analyze(block.get(i).statement);
            if (isBarrier(block.get(i), a)) edges.add(new DependencyEdge(i, i, EdgeKind.BARRIER, -1));
            for (int j = i + 1; j < block.size(); j++) {
                InstructionInfo b = InstructionInfo.analyze(block.get(j).statement);
                int reg = firstIntersection(a.writes, b.reads);
                if (reg >= 0) edges.add(new DependencyEdge(i, j, EdgeKind.RAW, reg));
                reg = firstIntersection(a.reads, b.writes);
                if (reg >= 0) edges.add(new DependencyEdge(i, j, EdgeKind.WAR, reg));
                reg = firstIntersection(a.writes, b.writes);
                if (reg >= 0) edges.add(new DependencyEdge(i, j, EdgeKind.WAW, reg));
                if (memoryConflict(block.get(i), a, block.get(j), b))
                    edges.add(new DependencyEdge(i, j, EdgeKind.MEMORY, -1));
            }
        }
        return new DependencyGraph(block, edges);
    }

    /** Branches, jumps, syscall, and caller-supplied label targets are block boundaries. */
    public static List<int[]> basicBlocks(List<DynamicTraceRecorder.TraceEntry> trace,
                                          Set<Integer> branchTargetIndices) {
        List<int[]> result = new ArrayList<int[]>();
        int start = 0;
        for (int i = 0; i < trace.size(); i++) {
            InstructionInfo info = InstructionInfo.analyze(trace.get(i).statement);
            boolean split = info.isBranch || info.isJump
                    || "syscall".equalsIgnoreCase(trace.get(i).statement.getInstruction().getName());
            if (branchTargetIndices != null && branchTargetIndices.contains(Integer.valueOf(i))) {
                if (start < i) result.add(new int[] { start, i });
                start = i;
                continue;
            }
            if (split) {
                if (start < i) result.add(new int[] { start, i });
                start = i + 1;
            }
        }
        if (start < trace.size()) result.add(new int[] { start, trace.size() });
        return result;
    }

    /** Greedy list scheduling; blocks of eight instructions use exhaustive search. */
    public static Result suggest(List<DynamicTraceRecorder.TraceEntry> block, PipelineConfig config) {
        DependencyGraph graph = buildGraph(block);
        for (DependencyEdge edge : graph.edges)
            if (edge.kind == EdgeKind.BARRIER) return result(block, block, graph, config);
        List<DynamicTraceRecorder.TraceEntry> candidate = block.size() <= 8
                ? exhaustive(graph, config) : greedy(graph, config);
        return result(block, candidate, graph, config);
    }

    /** Accepts any candidate ordering, not just one generated by suggest. */
    public static boolean isValidImprovement(List<DynamicTraceRecorder.TraceEntry> original,
                                             List<DynamicTraceRecorder.TraceEntry> candidate,
                                             PipelineConfig config) {
        DependencyGraph graph = buildGraph(original);
        if (!sameMembers(original, candidate) || !isLegal(graph, candidate)) return false;
        return schedule(original, config).totalCycles() > schedule(candidate, config).totalCycles();
    }

    private static Result result(List<DynamicTraceRecorder.TraceEntry> original,
                                 List<DynamicTraceRecorder.TraceEntry> candidate,
                                 DependencyGraph graph, PipelineConfig config) {
        PipelineSchedule beforeSchedule = schedule(original, config);
        PipelineSchedule afterSchedule = schedule(candidate, config);
        Map<StallCause,Integer> removed = new EnumMap<StallCause,Integer>(StallCause.class);
        for (StallCause cause : StallCause.values()) {
            int before = beforeSchedule.statistics().cyclesLostByCause.get(cause).intValue();
            int after = afterSchedule.statistics().cyclesLostByCause.get(cause).intValue();
            removed.put(cause, Integer.valueOf(Math.max(0, before - after)));
        }
        return new Result(original, candidate, graph,
                afterSchedule.totalCycles() < beforeSchedule.totalCycles(),
                beforeSchedule.totalCycles(), afterSchedule.totalCycles(),
                beforeSchedule.statistics().cpi, afterSchedule.statistics().cpi, removed);
    }

    private static List<DynamicTraceRecorder.TraceEntry> greedy(DependencyGraph graph, PipelineConfig config) {
        List<Integer> order = new ArrayList<Integer>();
        while (order.size() < graph.instructions.size()) {
            List<Integer> ready = ready(graph, order);
            int best = ready.get(0); int bestCycles = Integer.MAX_VALUE;
            for (Integer x : ready) {
                List<Integer> trial = new ArrayList<Integer>(order); trial.add(x);
                List<DynamicTraceRecorder.TraceEntry> full = complete(graph, trial);
                int cycles = schedule(full, config).totalCycles();
                if (cycles < bestCycles || cycles == bestCycles && x.intValue() < best) {
                    best = x.intValue(); bestCycles = cycles;
                }
            }
            order.add(Integer.valueOf(best));
        }
        return materialize(graph.instructions, order);
    }

    private static List<DynamicTraceRecorder.TraceEntry> exhaustive(DependencyGraph graph, PipelineConfig config) {
        Search search = new Search(graph, config);
        search.visit(new ArrayList<Integer>());
        return materialize(graph.instructions, search.bestOrder);
    }

    private static final class Search {
        final DependencyGraph graph; final PipelineConfig config;
        int bestCycles = Integer.MAX_VALUE; List<Integer> bestOrder = new ArrayList<Integer>();
        Search(DependencyGraph g, PipelineConfig c) { graph=g; config=c; }
        void visit(List<Integer> order) {
            if (order.size() == graph.instructions.size()) {
                int cycles = schedule(materialize(graph.instructions, order), config).totalCycles();
                if (cycles < bestCycles) { bestCycles=cycles; bestOrder=new ArrayList<Integer>(order); }
                return;
            }
            for (Integer x : ready(graph, order)) { order.add(x); visit(order); order.remove(order.size()-1); }
        }
    }

    private static List<Integer> ready(DependencyGraph graph, List<Integer> order) {
        Set<Integer> done = new HashSet<Integer>(order); List<Integer> ready = new ArrayList<Integer>();
        for (int i=0; i<graph.instructions.size(); i++) if (!done.contains(Integer.valueOf(i))) {
            boolean ok=true;
            for (DependencyEdge e: graph.edges) if (e.to==i && e.from!=i && !done.contains(Integer.valueOf(e.from))) { ok=false; break; }
            if (ok) ready.add(Integer.valueOf(i));
        }
        return ready;
    }

    private static List<DynamicTraceRecorder.TraceEntry> complete(DependencyGraph graph, List<Integer> prefix) {
        List<Integer> order = new ArrayList<Integer>(prefix);
        while (order.size() < graph.instructions.size()) order.add(ready(graph, order).get(0));
        return materialize(graph.instructions, order);
    }
    private static List<DynamicTraceRecorder.TraceEntry> materialize(List<DynamicTraceRecorder.TraceEntry> source, List<Integer> order) {
        List<DynamicTraceRecorder.TraceEntry> out = new ArrayList<DynamicTraceRecorder.TraceEntry>();
        for (Integer i: order) out.add(source.get(i.intValue()));
        return out;
    }
    private static boolean isLegal(DependencyGraph graph, List<DynamicTraceRecorder.TraceEntry> candidate) {
        Map<DynamicTraceRecorder.TraceEntry,Integer> pos = new HashMap<DynamicTraceRecorder.TraceEntry,Integer>();
        for (int i=0;i<candidate.size();i++) pos.put(candidate.get(i), Integer.valueOf(i));
        for (DependencyEdge e: graph.edges) if (e.from != e.to) {
            DynamicTraceRecorder.TraceEntry from=graph.instructions.get(e.from), to=graph.instructions.get(e.to);
            if (pos.get(from).intValue() > pos.get(to).intValue()) return false;
        }
        for (DependencyEdge e: graph.edges) if (e.kind == EdgeKind.BARRIER) {
            if (pos.get(graph.instructions.get(e.from)).intValue() != e.from) return false;
        }
        return true;
    }
    private static boolean sameMembers(List<DynamicTraceRecorder.TraceEntry> a, List<DynamicTraceRecorder.TraceEntry> b) {
        return a.size()==b.size() && new HashSet<DynamicTraceRecorder.TraceEntry>(a).equals(new HashSet<DynamicTraceRecorder.TraceEntry>(b));
    }
    private static PipelineSchedule schedule(List<DynamicTraceRecorder.TraceEntry> entries, PipelineConfig config) {
        return PipelineSchedule.build(DynamicTraceRecorder.TraceResult.synthetic(entries), config);
    }
    private static boolean isBarrier(DynamicTraceRecorder.TraceEntry entry, InstructionInfo info) {
        return info.isBranch || info.isJump || "syscall".equalsIgnoreCase(
                entry.statement.getInstruction().getName());
    }

    private static int firstIntersection(mars.simulator.pipeline.RegSet a,
                                         mars.simulator.pipeline.RegSet b) {
        for (int i = 0; i < 128; i++) if (a.contains(i) && b.contains(i)) return i;
        return -1;
    }

    private static boolean memoryConflict(DynamicTraceRecorder.TraceEntry ea, InstructionInfo a,
                                          DynamicTraceRecorder.TraceEntry eb, InstructionInfo b) {
        if (!a.readsMemory && !a.writesMemory || !b.readsMemory && !b.writesMemory) return false;
        if (!a.writesMemory && !b.writesMemory) return false;
        if (provablyDistinct(ea, eb)) return false;
        return true; // Conservative: no reorder across stores or store/load without proof.
    }
    private static boolean provablyDistinct(DynamicTraceRecorder.TraceEntry a, DynamicTraceRecorder.TraceEntry b) {
        int[] x=a.statement.getOperands(), y=b.statement.getOperands();
        if (x==null || y==null || x.length<3 || y.length<3 || x[2]!=y[2]) return false;
        int wx=memoryWidth(a.statement.getInstruction().getName()), wy=memoryWidth(b.statement.getInstruction().getName());
        long left=x[1], right=y[1];
        return left + wx <= right || right + wy <= left;
    }
    /** Access width in bytes. Underestimating a width would wrongly prove two accesses disjoint. */
    private static int memoryWidth(String name) {
        String n = name.toLowerCase();
        if (n.equals("sb") || n.equals("lb") || n.equals("lbu")) return 1;
        if (n.equals("sh") || n.equals("lh") || n.equals("lhu")) return 2;
        if (n.equals("ldc1") || n.equals("sdc1")) return 8;
        return 4;
    }

    /**
     * Runs the original and candidate sources through MARS one after the other and compares
     * final GPRs, HI/LO, FP registers and every byte either program wrote.
     *
     * <p>Each source is assembled immediately before it runs. MARS keeps one global memory and
     * {@code Assembler.assemble} clears it, so two programs assembled up front would both
     * execute whichever was assembled last. (The earlier {@code verify(MIPSprogram, MIPSprogram)}
     * had exactly this defect and always reported equivalence.) The check uses the program's own
     * inputs only; it is not a proof of equivalence on other inputs.</p>
     */
    public static VerificationResult verifySources(java.io.File original, java.io.File candidate, int instructionCap) {
        if (original == null || candidate == null) throw new IllegalArgumentException("programs are required");
        RunState a = assembleAndRun(original, instructionCap);
        RunState b = assembleAndRun(candidate, instructionCap);
        if (a.error != null || b.error != null)
            return new VerificationResult(false, a.completed, b.completed,
                    "Could not verify: " + (a.error != null ? "original: " + a.error : "candidate: " + b.error));
        if (!a.completed || !b.completed)
            return new VerificationResult(false, a.completed, b.completed,
                    "Could not verify: a program did not finish within " + instructionCap + " instructions");
        Set<Integer> addresses = new HashSet<Integer>(a.memory.keySet());
        addresses.addAll(b.memory.keySet());
        boolean same = a.registers.equals(b.registers);
        for (Integer address : addresses) {
            Integer x = a.memory.get(address), y = b.memory.get(address);
            if (x == null ? y != null && y.intValue() != 0 : !x.equals(y == null ? Integer.valueOf(0) : y)) same = false;
        }
        return new VerificationResult(same, true, true,
                same ? "Final registers and written memory match on this program's inputs"
                     : "Final state differs; candidate is NOT safe");
    }

    private static RunState assembleAndRun(java.io.File source, int cap) {
        MIPSprogram old = Globals.program;
        StateObserver observer = new StateObserver();
        boolean done = false;
        try {
            MIPSprogram program = new MIPSprogram();
            program.readSource(source.getPath());
            program.tokenize();
            ArrayList<MIPSprogram> programs = new ArrayList<MIPSprogram>();
            programs.add(program);
            program.assemble(programs, true);
            Globals.program = program;
            RegisterFile.resetRegisters(); Coprocessor0.resetRegisters(); Coprocessor1.resetRegisters();
            RegisterFile.initializeProgramCounter(true);
            Memory.getInstance().addObserver(observer);
            done = program.simulate(cap);
        } catch (ProcessingException e) {
            // Normal MARS exits (exit syscall) complete without an exception; this is a real error.
            return new RunState(false, new HashMap<Integer, Integer>(), new HashMap<Integer, Integer>(), String.valueOf(e.errors() == null ? e : e.errors().generateErrorReport()));
        } finally {
            Memory.getInstance().deleteObserver(observer);
            Globals.program = old;
        }
        Map<Integer, Integer> regs = new HashMap<Integer, Integer>();
        for (int i = 0; i < RegisterFile.getRegisters().length; i++)
            regs.put(Integer.valueOf(i), Integer.valueOf(RegisterFile.getRegisters()[i].getValueNoNotify()));
        regs.put(Integer.valueOf(33), Integer.valueOf(RegisterFile.getValue(33)));
        regs.put(Integer.valueOf(34), Integer.valueOf(RegisterFile.getValue(34)));
        for (int i = 0; i < Coprocessor1.getRegisters().length; i++)
            regs.put(Integer.valueOf(64 + i), Integer.valueOf(Coprocessor1.getRegisters()[i].getValueNoNotify()));
        Map<Integer, Integer> memory = new HashMap<Integer, Integer>();
        for (Integer address : observer.addresses) {
            try { memory.put(address, Integer.valueOf(Memory.getInstance().getByte(address.intValue()))); }
            catch (Exception ignored) { memory.put(address, Integer.valueOf(0)); }
        }
        // Leave the global simulator clean so a later recording does not inherit this run's PC/registers.
        RegisterFile.resetRegisters(); Coprocessor0.resetRegisters(); Coprocessor1.resetRegisters();
        RegisterFile.initializeProgramCounter(Globals.getSettings().getStartAtMain());
        return new RunState(done, regs, memory, null);
    }

    private static final class RunState {
        final boolean completed; final Map<Integer, Integer> registers, memory; final String error;
        RunState(boolean c, Map<Integer, Integer> r, Map<Integer, Integer> w, String e) { completed = c; registers = r; memory = w; error = e; }
    }

    private static final class StateObserver implements Observer {
        final Set<Integer> addresses = new HashSet<Integer>();
        public void update(Observable o, Object x) {
            if (x instanceof MemoryAccessNotice) {
                MemoryAccessNotice n = (MemoryAccessNotice) x;
                if (n.accessIsFromMIPS() && n.getAccessType() == AccessNotice.WRITE)
                    for (int i = 0; i < n.getLength(); i++) addresses.add(Integer.valueOf(n.getAddress() + i));
            }
        }
    }
}
