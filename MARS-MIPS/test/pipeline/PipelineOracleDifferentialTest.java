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
import mars.simulator.pipeline.model.PipelineConfig.BranchPolicy;
import mars.simulator.pipeline.model.PipelineConfig.BranchResolutionStage;
import mars.simulator.pipeline.model.PipelineConfig.ForwardingMode;
import mars.simulator.pipeline.model.PipelineSchedule;
import mars.simulator.pipeline.model.PipelineStage;

/**
 * Differential test: {@link PipelineSchedule} (a cycle-stepping state machine) against an
 * independent closed-form reference.
 *
 * <p>The reference never steps a pipeline. It computes, for every dynamic instruction i, the
 * first cycle it occupies IF (F), ID (D) and EX (X) from three recurrences:
 * <pre>
 *   F[i] = max(D[i-1], redirect[i])      IF is free once i-1 has moved to ID
 *   D[i] = max(F[i]+1, X[i-1])           ID is free once i-1 has moved to EX
 *   X[i] = least x &gt; D[i] such that the data rules hold in the last ID cycle x-1
 * </pre>
 * and charges control penalties by moving the redirect point of the instruction after a
 * resolved branch to (resolution cycle + 1). MEM = X+1 and WB = X+2 always.
 *
 * <p>Register read/write sets come from the <em>generator</em> (which knows what it emitted),
 * not from {@code InstructionInfo}, so the test also validates the instruction-semantics layer
 * and the recorder's taken/not-taken inference on every generated program.
 *
 * <p>Programs are random, loop-free, forward-branching code over a 5-register pool so that
 * dependences are dense. Each is run over the full configuration grid.
 */
public class PipelineOracleDifferentialTest {
    static int failures = 0;
    static long backwardBranches = 0, backwardTaken = 0, calls = 0, returns = 0;
    static int printed = 0;
    static final java.util.Map<String, Integer> byKind = new java.util.TreeMap<String, Integer>();

    static final int TEXT_BASE = 0x00400000;
    static final int HI = 32, LO = 33;
    static final int[] POOL = {8, 9, 10, 11, 12};   // $t0..$t4
    static final int S0 = 16;

    /** One static instruction as emitted by the generator, with independent semantics. */
    static final class Op {
        String text;
        int[] reads = new int[0];
        int[] writes = new int[0];
        boolean load, store, branch, jump, jumpRegister;
        int storeData = -1, base = -1;
        boolean taken;            // intended outcome (conditional branches)
        int targetIndex = -1;     // static index of the label
        boolean fixedTarget;      // loop/call targets must not be clamped to the exit sequence
        boolean control() { return branch || jump; }
    }

    public static void main(String[] args) throws Exception {
        Globals.initialize(false);
        int programs = Integer.getInteger("oracle.programs", 120);
        long seed = Long.getLong("oracle.seed", 20260101L);
        Random rnd = new Random(seed);
        long schedules = 0;
        for (int p = 0; p < programs; p++) {
            boolean allowSkip1 = (p % 2 == 0);
            List<Op> ops = generate(rnd, 6 + rnd.nextInt(14), allowSkip1);
            String asm = emit(ops);
            for (int mode = 0; mode < 2; mode++) {
                boolean delayed = mode == 1;
                if (delayed && allowSkip1) continue; // skip=1 is ambiguous under delayed branching
                DynamicTraceRecorder.TraceResult trace = record(asm, delayed);
                List<Op> dyn = new ArrayList<Op>();
                int[] pcs = new int[trace.entries.size()];
                for (int i = 0; i < pcs.length; i++) {
                    pcs[i] = trace.entries.get(i).pc;
                    dyn.add(ops.get((pcs[i] - TEXT_BASE) >> 2));
                }
                checkRecorder(asm, trace, dyn);
                boolean[] tk = takenFromPcs(dyn, pcs, trace.delayedBranching);
                for (int i = 0; i < dyn.size(); i++) {
                    Op o = dyn.get(i);
                    if (o.branch && o.targetIndex <= ((pcs[i] - TEXT_BASE) >> 2)) { backwardBranches++; if (tk[i]) backwardTaken++; }
                    if (o.jump && !o.jumpRegister && o.writes.length > 0) calls++;
                    if (o.jumpRegister) returns++;
                }
                for (ForwardingMode f : ForwardingMode.values())
                    for (boolean fh : new boolean[] {true, false})
                        for (BranchResolutionStage st : BranchResolutionStage.values())
                            for (BranchPolicy bp : BranchPolicy.values())
                                for (int size : new int[] {1, 4, 64}) {
                                    if ((bp != BranchPolicy.ONE_BIT && bp != BranchPolicy.TWO_BIT) && size != 64) continue;
                                    PipelineConfig cfg = new PipelineConfig(f, fh, st, bp, delayed, size);
                                    compare(asm, trace, dyn, pcs, cfg);
                                    schedules++;
                                }
            }
        }
        if (shortest != null) System.out.println("SHORTEST: " + shortestWhy + "\n" + shortest);
        if (failures > 0) {
            System.out.println("mismatches by kind: " + byKind);
            throw new AssertionError(failures + " oracle mismatch(es); see output above");
        }
        System.out.println("PipelineOracleDifferentialTest: PASS (" + programs + " programs, "
                + schedules + " schedules, seed " + seed + "; coverage: " + backwardBranches
                + " dynamic backward branches (" + backwardTaken + " taken), " + calls + " jal, " + returns + " jr)");
    }

    // ------------------------------------------------------------------ reference model

    static void compare(String asm, DynamicTraceRecorder.TraceResult trace, List<Op> dyn, int[] pcs, PipelineConfig cfg) {
        int n = dyn.size();
        int[] expectX = reference(dyn, pcs, cfg, trace.delayedBranching);
        PipelineSchedule s;
        try {
            s = PipelineSchedule.build(trace, cfg);
        } catch (Throwable t) {
            fail(asm, cfg, "schedule threw " + t);
            return;
        }
        int expectTotal = expectX[n - 1] + 3;
        if (s.totalCycles() != expectTotal) {
            fail(asm, cfg, "total cycles: model " + s.totalCycles() + " vs reference " + expectTotal);
            return;
        }
        int[] actualX = new int[n];
        java.util.Arrays.fill(actualX, -1);
        for (int c = 0; c < s.totalCycles(); c++) {
            PipelineSchedule.Cell cell = s.cell(c, PipelineStage.EX);
            if (cell.instructionIndex >= 0) {
                if (actualX[cell.instructionIndex] != -1) { fail(asm, cfg, "instr " + cell.instructionIndex + " in EX twice"); return; }
                actualX[cell.instructionIndex] = c;
            }
        }
        for (int i = 0; i < n; i++) {
            if (actualX[i] != expectX[i]) {
                fail(asm, cfg, "EX cycle of dynamic instr " + i + " (" + dyn.get(i).text + "): model "
                        + actualX[i] + " vs reference " + expectX[i]);
                return;
            }
            // MEM and WB must follow EX back-to-back, one instruction per stage per cycle.
            if (s.cell(actualX[i] - 1, PipelineStage.ID).instructionIndex != i) {
                fail(asm, cfg, "instr " + i + " is not drawn in ID in the cycle before its EX cycle");
                return;
            }
            if (s.cell(actualX[i] + 1, PipelineStage.MEM).instructionIndex != i
                    || s.cell(actualX[i] + 2, PipelineStage.WB).instructionIndex != i) {
                fail(asm, cfg, "instr " + i + " does not flow EX->MEM->WB without gaps");
                return;
            }
        }
        int lost = 0;
        for (Integer v : s.statistics().cyclesLostByCause.values()) lost += v;
        if (lost != s.totalCycles() - (n + 4)) fail(asm, cfg, "cycle accounting: lost " + lost + " vs " + (s.totalCycles() - (n + 4)));
    }

    /** Outcome of every dynamic conditional branch, read off the executed PC sequence. */
    static boolean[] takenFromPcs(List<Op> dyn, int[] pcs, boolean delayedTrace) {
        int n = dyn.size();
        boolean[] taken = new boolean[n];
        for (int i = 0; i < n; i++) {
            Op o = dyn.get(i);
            if (!o.branch) continue;
            int succ = i + 1 + (delayedTrace ? 1 : 0);
            taken[i] = succ < n && pcs[succ] == TEXT_BASE + 4 * o.targetIndex;
        }
        return taken;
    }

    static int[] reference(List<Op> dyn, int[] pcs, PipelineConfig cfg, boolean delayedTrace) {
        int n = dyn.size();
        boolean[] takenDyn = takenFromPcs(dyn, pcs, delayedTrace);
        int[] F = new int[n], D = new int[n], X = new int[n];
        int[] redirect = new int[n + 2];
        boolean[] oneBit = new boolean[cfg.predictorTableSize];
        byte[] twoBit = new byte[cfg.predictorTableSize];
        java.util.Arrays.fill(twoBit, (byte) 1);
        int dist = cfg.branchResolutionStage.ordinal() + 1;
        for (int i = 0; i < n; i++) {
            F[i] = i == 0 ? 0 : Math.max(D[i - 1], redirect[i]);
            D[i] = i == 0 ? F[i] + 1 : Math.max(F[i] + 1, X[i - 1]);
            int x = D[i] + 1;
            while (!dataOk(dyn, X, i, x - 1, cfg)) x++;
            X[i] = x;
            Op o = dyn.get(i);
            if (!o.control()) continue;
            // j/jal carry their target in the instruction word, so they redirect fetch after decode
            // regardless of where conditional branches resolve; jr/jalr need the register value.
            boolean directJump = o.jump && !o.jumpRegister;
            BranchResolutionStage where = directJump ? BranchResolutionStage.ID : cfg.branchResolutionStage;
            int resolve = where == BranchResolutionStage.ID ? x - 1
                    : where == BranchResolutionStage.EX ? x : x + 1;
            int hidden = (cfg.delaySlotEnabled && delayedTrace && i + 1 < n) ? 1 : 0;
            int base;
            if (o.jump) {
                base = o.jumpRegister ? dist : 1;
            } else {
                switch (cfg.branchPolicy) {
                    case STALL: base = dist; break;
                    case PREDICT_NOT_TAKEN: base = takenDyn[i] ? dist : 0; break;
                    default: {
                        int slot = (pcs[i] >>> 2) % cfg.predictorTableSize;
                        boolean predicted;
                        if (cfg.branchPolicy == BranchPolicy.ONE_BIT) { predicted = oneBit[slot]; oneBit[slot] = takenDyn[i]; }
                        else {
                            predicted = twoBit[slot] >= 2;
                            if (takenDyn[i] && twoBit[slot] < 3) twoBit[slot]++;
                            if (!takenDyn[i] && twoBit[slot] > 0) twoBit[slot]--;
                        }
                        base = predicted == takenDyn[i] ? 0 : dist;
                    }
                }
            }
            if (base > 0) {
                int succ = i + 1 + hidden;
                if (succ < n) redirect[succ] = Math.max(redirect[succ], resolve + 1);
            }
        }
        return X;
    }

    /** Data rules for the instruction in its last ID cycle t (derived from the documented hazard table). */
    static boolean dataOk(List<Op> dyn, int[] X, int i, int t, PipelineConfig cfg) {
        Op c = dyn.get(i);
        boolean needsInID = c.control() && cfg.branchResolutionStage == BranchResolutionStage.ID;
        boolean full = cfg.forwardingMode == ForwardingMode.FULL;
        boolean none = cfg.forwardingMode == ForwardingMode.NONE;
        for (int r : c.reads) {
            if (r == 0) continue;
            int p = -1;
            for (int j = i - 1; j >= 0 && p < 0; j--) for (int w : dyn.get(j).writes) if (w == r) { p = j; break; }
            if (p < 0) continue;
            int st = t - X[p];            // 0 = producer in EX, 1 = MEM, 2 = WB, >=3 retired
            if (st >= 3) continue;
            Op prod = dyn.get(p);
            if (st == 2) { if (!cfg.regFileWritesFirstHalf && !(needsInID && full)) return false; continue; }
            if (none) return false;
            if (needsInID) { if (st == 0 || prod.load) return false; continue; }
            if (st == 0) {
                if (prod.load && !(full && c.store && c.storeData == r && c.base != r)) return false;
                continue;
            }
            if (!full) return false;      // st == 1, EX/MEM-only has no MEM/WB bypass
        }
        return true;
    }

    // ------------------------------------------------------------------ recorder cross-check

    static void checkRecorder(String asm, DynamicTraceRecorder.TraceResult trace, List<Op> dyn) {
        if (!trace.completed || trace.truncated || trace.exception != null) {
            fail(asm, null, "generated program did not complete cleanly");
            return;
        }
        int[] pcs = new int[dyn.size()];
        for (int i = 0; i < pcs.length; i++) pcs[i] = trace.entries.get(i).pc;
        boolean[] truth = takenFromPcs(dyn, pcs, trace.delayedBranching);
        for (int i = 0; i < dyn.size(); i++) {
            Op o = dyn.get(i);
            if (o.branch) {
                Boolean got = trace.entries.get(i).isTaken();
                if (got == null || got.booleanValue() != truth[i])
                    fail(asm, null, "recorder taken flag for dynamic instr " + i + " (" + o.text + "): " + got + " vs PC-derived " + truth[i]);
            }
            mars.simulator.pipeline.InstructionInfo info = mars.simulator.pipeline.InstructionInfo.analyze(trace.entries.get(i).statement);
            for (int r : o.reads) if (r != 0 && !info.reads.contains(r)) fail(asm, null, "InstructionInfo missing read r" + r + " of " + o.text);
            for (int w : o.writes) if (w != 0 && !info.writes.contains(w)) fail(asm, null, "InstructionInfo missing write r" + w + " of " + o.text);
            if (info.isLoad != o.load || info.isStore != o.store || info.isBranch != o.branch || info.isJump != o.jump)
                fail(asm, null, "InstructionInfo flags wrong for " + o.text + " (load/store/branch/jump)");
        }
    }

    // ------------------------------------------------------------------ generator

    static List<Op> generate(Random rnd, int bodyLength, boolean allowSkip1) {
        List<Op> ops = new ArrayList<Op>();
        Op lui = new Op(); lui.text = "lui $s0, 4097"; lui.writes = new int[] {S0}; ops.add(lui);
        boolean lastWasControl = false;
        while (ops.size() < bodyLength + 1) {
            Op o = random(rnd, ops.size(), lastWasControl, allowSkip1);
            ops.add(o);
            lastWasControl = o.control();
        }
        if (lastWasControl) { Op n = new Op(); n.text = "nop"; ops.add(n); }
        // Padding keeps every clamped branch target at least 3 instructions away, so a branch outcome
        // can always be read off the PC sequence (target == the instruction after a delay slot cannot).
        for (int i = 0; i < 3; i++) { Op nop = new Op(); nop.text = "nop"; ops.add(nop); }
        // Forward branches in the prefix may land at most at the start of region 2, never inside a loop.
        int region2 = ops.size();
        for (Op o : ops) if (o.control() && o.targetIndex > region2) o.targetIndex = region2;

        // Region 2: plain ops, counted loops (backward branch) and calls.
        boolean wantsCall = rnd.nextInt(3) > 0;
        int blocks = 1 + rnd.nextInt(3);
        List<Op> calls = new ArrayList<Op>();
        for (int b = 0; b < blocks; b++) {
            int kind = rnd.nextInt(3);
            if (kind == 0) {                                   // counted loop, 1..4 iterations
                Op init = new Op(); init.text = "addiu $17, $zero, " + (1 + rnd.nextInt(4));
                init.writes = new int[] {17}; ops.add(init);
                int head = ops.size();
                int bodyOps = 1 + rnd.nextInt(3);
                for (int i = 0; i < bodyOps; i++) ops.add(random(rnd, ops.size(), true, false)); // plain ops only
                Op dec = new Op(); dec.text = "addiu $17, $17, -1"; dec.reads = new int[] {17}; dec.writes = new int[] {17}; ops.add(dec);
                Op br = new Op(); br.text = "bne $17, $zero, "; br.branch = true; br.reads = new int[] {17, 0};
                br.targetIndex = head; br.fixedTarget = true; ops.add(br);
                ops.add(random(rnd, ops.size(), true, false));      // delay slot / fall-through op
            } else if (kind == 1 && wantsCall && calls.size() < 2) {
                Op jal = new Op(); jal.text = "jal "; jal.jump = true; jal.writes = new int[] {31};
                jal.fixedTarget = true; jal.targetIndex = -2;       // patched below to the function label
                ops.add(jal); calls.add(jal);
                ops.add(random(rnd, ops.size(), true, false));      // delay slot / return point
            } else {
                ops.add(random(rnd, ops.size(), true, false));
            }
        }
        Op li = new Op(); li.text = "addiu $v0, $zero, 10"; li.writes = new int[] {2}; ops.add(li);
        Op sc = new Op(); sc.text = "syscall"; sc.reads = new int[] {2, 4, 5, 6, 7}; sc.writes = new int[] {2}; ops.add(sc);
        if (!calls.isEmpty()) {
            int fn = ops.size();
            int fbody = 1 + rnd.nextInt(3);
            for (int i = 0; i < fbody; i++) ops.add(random(rnd, ops.size(), true, false));
            Op jr = new Op(); jr.text = "jr $31"; jr.jump = true; jr.jumpRegister = true; jr.reads = new int[] {31}; ops.add(jr);
            Op slot = new Op(); slot.text = "nop"; ops.add(slot);
            for (Op c : calls) c.targetIndex = fn;
        }
        return ops;
    }

    static int reg(Random r) { return POOL[r.nextInt(POOL.length)]; }
    static String n(int r) { return "$" + r; }

    static Op random(Random rnd, int index, boolean previousControl, boolean allowSkip1) {
        Op o = new Op();
        int k = previousControl ? rnd.nextInt(8) : rnd.nextInt(14);
        int a = reg(rnd), b = reg(rnd), d = reg(rnd);
        switch (k) {
            case 0: case 1: o.text = "addu " + n(d) + ", " + n(a) + ", " + n(b); o.reads = new int[] {a, b}; o.writes = new int[] {d}; break;
            case 2: o.text = "addiu " + n(d) + ", " + n(a) + ", " + rnd.nextInt(50); o.reads = new int[] {a}; o.writes = new int[] {d}; break;
            case 3: case 4: o.text = "lw " + n(d) + ", " + 4 * rnd.nextInt(8) + "($s0)"; o.reads = new int[] {S0}; o.writes = new int[] {d}; o.load = true; break;
            case 5: o.text = "sw " + n(a) + ", " + 4 * rnd.nextInt(8) + "($s0)"; o.reads = new int[] {a, S0}; o.store = true; o.storeData = a; o.base = S0; break;
            case 6: o.text = "sll " + n(d) + ", " + n(a) + ", 2"; o.reads = new int[] {a}; o.writes = new int[] {d}; break;
            case 7: o.text = "nop"; break;
            case 8: o.text = "mult " + n(a) + ", " + n(b); o.reads = new int[] {a, b}; o.writes = new int[] {HI, LO}; break;
            case 9: o.text = (rnd.nextBoolean() ? "mflo " : "mfhi ") + n(d); o.reads = new int[] {o.text.startsWith("mflo") ? LO : HI}; o.writes = new int[] {d}; break;
            case 10: case 11: { // conditional branch with a deterministic outcome
                boolean t = rnd.nextBoolean();
                o.branch = true; o.taken = t;
                if (rnd.nextInt(4) == 0) { o.text = (t ? "bgez" : "bltz") + " $zero, "; o.reads = new int[] {0}; }
                else { o.text = (t ? "beq " : "bne ") + n(a) + ", " + n(a) + ", "; o.reads = new int[] {a}; }
                o.targetIndex = index + 1 + skip(rnd, allowSkip1);
                break;
            }
            case 12: o.jump = true; o.text = "j "; o.targetIndex = index + 1 + skip(rnd, allowSkip1); break;
            default: o.text = "lui " + n(d) + ", " + rnd.nextInt(100); o.writes = new int[] {d}; break;
        }
        return o;
    }

    static int skip(Random rnd, boolean allowSkip1) { return (allowSkip1 ? 1 : 2) + rnd.nextInt(allowSkip1 ? 3 : 2); }

    static String emit(List<Op> ops) {
        StringBuilder sb = new StringBuilder(".data\nbuf: .word 1,2,3,4,5,6,7,8\n.text\nmain:\n");
        boolean[] labelled = new boolean[ops.size() + 1];
        for (Op o : ops) if (o.control() && o.targetIndex >= 0) labelled[o.targetIndex] = true;
        for (int i = 0; i < ops.size(); i++) {
            if (labelled[i]) sb.append("L").append(i).append(":\n");
            Op o = ops.get(i);
            sb.append("  ").append(o.text);
            if (o.control() && o.targetIndex >= 0) sb.append("L").append(o.targetIndex);
            sb.append("\n");
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ plumbing

    static DynamicTraceRecorder.TraceResult record(String asm, boolean delayed) throws Exception {
        Globals.getSettings().setDelayedBranchingEnabledNonPersistent(delayed);
        File f = File.createTempFile("oracle", ".asm");
        f.deleteOnExit();
        FileWriter w = new FileWriter(f); w.write(asm); w.close();
        MIPSprogram p = new MIPSprogram();
        p.readSource(f.getPath());
        p.tokenize();
        ArrayList<MIPSprogram> l = new ArrayList<MIPSprogram>();
        l.add(p);
        p.assemble(l, true);
        return new DynamicTraceRecorder(100000).record(p);
    }

    static void fail(String asm, PipelineConfig cfg, String why) {
        failures++;
        String key = cfg == null ? "recorder/semantics" : cfg.forwardingMode + " delay=" + cfg.delaySlotEnabled
                + " resolve=" + cfg.branchResolutionStage;
        Integer old = byKind.get(key);
        byKind.put(key, old == null ? 1 : old + 1);
        boolean want = System.getProperty("oracle.only") == null || (cfg != null && key.startsWith(System.getProperty("oracle.only")));
        if (want && (System.getProperty("oracle.shortest") != null ? (shortest == null || asm.length() < shortest.length()) : printed++ < 6)) {
            if (System.getProperty("oracle.shortest") != null) { shortest = asm; shortestWhy = why + " cfg=" + key + " fh=" + (cfg==null?"":cfg.regFileWritesFirstHalf) + " pol=" + (cfg==null?"":cfg.branchPolicy); }
            else {
            System.out.println("MISMATCH: " + why);
            if (cfg != null) System.out.println("  config: " + cfg.forwardingMode + " firstHalf=" + cfg.regFileWritesFirstHalf
                    + " resolve=" + cfg.branchResolutionStage + " policy=" + cfg.branchPolicy + " delay=" + cfg.delaySlotEnabled
                    + " table=" + cfg.predictorTableSize);
            System.out.println("  program:\n" + asm.replace("\n", "\n    "));
            }
        }
    }
    static String shortest, shortestWhy;
}
