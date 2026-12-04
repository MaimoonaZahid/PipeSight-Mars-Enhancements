# Evaluation and validation

This document says what has been checked about PipeSight, how, and what has **not** been checked.
Everything here is reproducible from the repository; commands are in §6.

## 1. What is being validated

PipeSight's central artefact is a trace-driven timing model of a five-stage MIPS pipeline
(`docs/TIMING_MODEL.md`) and the analyses built on it: per-cause cycle attribution, hazard
explanations, a design-space sweep, misconception diagnosis (predict-first), and a reordering
advisor. Two questions matter: *does the implementation compute what the specification says*, and
*do the analyses built on it make claims that hold*. Whether the model matches any particular real
silicon is a modelling question, not a correctness one: it is a teaching model with documented
simplifications (`TIMING_MODEL.md` §5).

## 2. Validation layers

| # | Layer | Method | Scale |
|---|---|---|---|
| L1 | Textbook cases | Hand-derived cycle counts (ALU/load dependences, forwarding modes, store-data forwarding, branch penalties) | `PipelineTextbookTimingTest`, `PipelineGroundTruthTest` |
| L2 | Differential testing | Independent closed-form reference model vs. `PipelineSchedule` on random programs; compares every instruction's EX cycle, total cycles, EX→MEM→WB continuity, the instruction is drawn in ID before EX, and cycle accounting | 1,000 programs × 216 configurations = **216,000 schedules, 0 mismatches** |
| L3 | Semantics cross-check | For every generated instruction the generator's own read/write sets, load/store/branch/jump flags and the recorder's taken/not-taken flag are compared with `InstructionInfo` and `DynamicTraceRecorder` | every dynamic instruction of the L2 corpus |
| L4 | Reordering soundness | Random straight-line blocks with dense register and memory aliasing; every reordering the advisor proposes is assembled and executed in MARS next to the original and the final registers and written memory are compared | 600 programs × 3 forwarding modes = 1,800 block/config pairs; **927 reorderings proposed, all state-equivalent and strictly faster** |
| L5 | Test sensitivity | Five bugs deliberately seeded into the engine (ignore load-use, delay slot hides nothing, inverted register-file rule, jumps resolved in the configured stage, off-by-one two-bit threshold) | **5 of 5 detected** (221 – 2,168 mismatches each) |
| L6 | Diagnosis validity | Each misconception mutant is generated, then diagnosed from its own answers, on two different machines; a mutant must be uniquely identified wherever it is observable on the fixtures | `PredictFirstAnalyzerTest`, `PredictFirstMutantValidityTest` |

The L2 generator emits loop-free random programs over a five-register pool (so dependences are
dense) with loads, stores, ALU ops, HI/LO traffic, deterministic forward branches (taken and not
taken) and `j`, each run both with and without MARS delayed branching, over forwarding ×
register-file timing × resolution stage × branch policy × delay slot × predictor table size.

**Independence.** The reference model is a separate implementation of the specification, and its
register read/write sets do not come from the code under test. It is *not* an independent
statement of what hardware does: it validates the implementation against the specification. During
development the original cycle-stepping engine and the reference were also compared, and their
disagreements located the defects in §3.

## 3. Defects found and fixed by this validation

| Defect | How found | Effect before the fix |
|---|---|---|
| Plain `j` was never classified as a jump | L2 flags check, L3 | `j` cost 0 cycles in every configuration; every `j loop` back-edge was free. |
| `j`/`jal` resolved in the *configured* stage although documented as resolving after decode | L2 | With EX/MEM resolution a `j` really cost 2 or 3 cycles but was *accounted* as 1; a reconciliation step relabelled unrelated empty cells to hide the mismatch. |
| Delay slot interaction with flush (hazard on a slot instruction swallowed when a branch flushed; flush bubble overwrote the target's ID cell under MEM resolution) | L2 (≈3,600 mismatches) | Optimistic cycle counts and a missing ID cell in the diagram. |
| FP compare/branch: `c.cond.fmt` had no register reads and no flag write; `bc1t/bc1f` read nothing; doubles tracked only their even register | targeted probe, `InstructionSemanticsRegressionTest` | `ldc1 → c.eq.d → bc1t` showed no stalls. |
| `madd/msub` did not read HI/LO; `syscall` never wrote `$v0` | targeted probe | Missed RAW dependences. |
| Two misconception mutants silently replaced the student's forwarding mode with "none" | L6 | "Forgets HI/LO" could not be diagnosed on a partially forwarding machine; the named misconception was not the one tested. |
| Recording after `verifySources` returned 0 instructions | L4 harness | Silent empty trace after verifying a reordering. |
| `run_tests.sh` could not fail (every test piped through `tail`; not executable in git) | review | Documented "fails on first error" was untrue. |

## 4. Results on the bundled programs

### Table 1. Cycles and CPI per bundled sample (resolve in EX, predict-not-taken, RF writes first half)

| Sample | Instr. | Full fwd (cycles / CPI) | EX/MEM-only | No fwd | Load-use | Control | Other RAW |
|---|---:|---:|---:|---:|---:|---:|---:|
| Array sum: load-use loop | 27 | 41 / 1.519 | 45 / 1.667 | 57 / 2.111 | 4 | 6 | 0 |
| Array sum: manually reordered | 27 | 37 / 1.370 | 41 / 1.519 | 45 / 1.667 | 0 | 6 | 0 |
| Bubble sort | 96 | 135 / 1.406 | 148 / 1.542 | 194 / 2.021 | 9 | 26 | 0 |
| Iterative Fibonacci | 46 | 64 / 1.391 | 73 / 1.587 | 91 / 1.978 | 0 | 14 | 0 |
| Hazard-free baseline | 8 | 12 / 1.500 | 12 / 1.500 | 14 / 1.750 | 0 | 0 | 0 |

(The three right-hand columns break down lost cycles under full forwarding.)

### Table 2. Design-space sweep (every forwarding x resolve-stage x branch-policy combination)

| Sample | Configs | Best CPI (config) | Worst CPI (config) | Worst / best |
|---|---:|---|---|---:|
| Array sum: load-use loop | 36 | 1.444 (FULL/EX/ONE_BIT/delay=false) | 2.333 (NONE/MEM/STALL/delay=false) | 1.62x |
| Array sum: manually reordered | 36 | 1.222 (FULL/ID/ONE_BIT/delay=false) | 1.889 (NONE/MEM/STALL/delay=false) | 1.55x |
| Bubble sort | 36 | 1.323 (FULL/EX/TWO_BIT/delay=false) | 2.406 (NONE/MEM/STALL/delay=false) | 1.82x |
| Iterative Fibonacci | 36 | 1.174 (FULL/EX/ONE_BIT/delay=false) | 2.196 (NONE/MEM/STALL/delay=false) | 1.87x |
| Hazard-free baseline | 36 | 1.500 (FULL/ID/STALL/delay=false) | 1.750 (NONE/ID/STALL/delay=false) | 1.17x |

Lost-cycle columns come from the exact attribution of `TIMING_MODEL.md` §2. In the first table
the comparison between the two array-sum programs is the reordering result: the manual
reordering removes all four load-use stalls (41 → 37 cycles under full forwarding; 45 → 41
without a MEM/WB bypass) and the hazard-free-in-theory baseline still pays pipeline fill.

## 5. What has not been evaluated

* **Learning outcomes.** No user study has been run. The predict-first activity and local logger
  (`STUDY.md`) are the instrument for one; claims that PipeSight improves understanding are
  hypotheses until that study exists.
* **Fidelity to a specific processor.** The model abstracts multi-cycle multiply/divide, caches,
  exceptions and structural hazards.
* **Programs outside the generator's shape.** L2 uses loop-free programs with forward branches;
  loops are covered by the bundled programs, fixtures, and the textbook tests, not by randomised
  comparison against the reference.
* **The GUI.** Layout and interaction were not exercised in a display session in this validation;
  the panels are constructed and driven headlessly (`ResearchPipelinePaneTest`,
  `PipelineSamplesTest`).

## 6. Reproducing

```bash
./run_tests.sh                                   # everything; non-zero exit on any failure
ORACLE_PROGRAMS=1000 ./run_tests.sh Oracle       # the 216,000-schedule run (about 30 s)
FUZZ_PROGRAMS=600 ./run_tests.sh Fuzz            # reordering soundness (about 40 s)
./run_eval.sh                                    # regenerates the tables in §4
```
