# PipeSight timing model — specification

This document defines exactly what PipeSight's five-stage pipeline model computes. It is the
reference that the code (`PipelineSchedule`) and the independent test oracle
(`PipelineOracleDifferentialTest`) are both written against.

PipeSight is **trace-driven**: MARS executes the program (architectural behaviour is MARS's), the
recorder captures the dynamic instruction sequence, and the model assigns each dynamic
instruction to pipeline stages cycle by cycle. The model never changes what the program computes.

## 1. Machine

Classic in-order MIPS pipeline: **IF, ID, EX, MEM, WB**, one instruction per stage per cycle,
separate instruction and data memories (no structural hazards), every operation takes one EX cycle
(multiply/divide latency is not modelled), no caches, no exceptions.

Configurable assumptions (`PipelineConfig`):

| Parameter | Values | Meaning |
|---|---|---|
| Forwarding | `FULL`, `EX_MEM_ONLY`, `NONE` | `FULL`: EX/MEM and MEM/WB bypass into EX. `EX_MEM_ONLY`: only the EX/MEM latch is bypassed. `NONE`: operands come only from the register file. |
| Register-file timing | write-first-half (default) / not | Whether a WB write is visible to an ID read in the same cycle. |
| Branch resolution | ID, EX, MEM | Stage at which a conditional branch / register jump redirects fetch. |
| Branch policy | `STALL`, `PREDICT_NOT_TAKEN`, `ONE_BIT`, `TWO_BIT` | Fetch policy before resolution. Predictors are PC-indexed tables of configurable size. |
| Delay slot | on/off | MIPS branch delay slot present (and recorded in the trace). |

## 2. Recurrences

Let `n` be the number of dynamic instructions. For instruction `i` define `F[i]`, `D[i]`, `X[i]` as the
first cycle it occupies IF, ID and EX (cycles start at 0):

```
F[i] = max(D[i-1], redirect[i])            F[0] = 0
D[i] = max(F[i] + 1, X[i-1])               D[0] = 1
X[i] = smallest x > D[i] such that dataOK(i, x-1)
```

MEM is `X[i]+1`, WB is `X[i]+2`. Total cycles = `X[n-1] + 3`, so a hazard-free trace takes `n + 4`.
`dataOK(i, t)` says instruction `i` may leave ID after cycle `t`; it is defined in §3. Every cycle
beyond `n+4` is exactly one of: a **front-end gap** `D[i] - X[i-1]` (ID starved after a redirect,
charged to the redirecting branch as `CONTROL_FLUSH`), or a **data stall** (one per cycle an
instruction waits in ID, charged to the hazard that held it). Attribution is therefore exact; the
per-cause counts always sum to `total - (n+4)`.

## 3. Data rules (`dataOK`)

For each register `r` read by `i`, let `p` be the youngest earlier instruction writing `r`
(`$zero` is never a dependence). At the last ID cycle `t`, `p` is in EX if `t = X[p]`, MEM if
`t = X[p]+1`, WB if `t = X[p]+2`, and retired afterwards (no constraint).

| Producer stage at `t` | Rule |
|---|---|
| WB | Stall (`RAW_NO_FORWARD`) iff register-file writes are **not** first-half and not (branch/jump needing the operand in ID under full forwarding). |
| EX or MEM, forwarding `NONE` | Stall (`RAW_NO_FORWARD`). |
| EX or MEM, consumer is a branch/jump resolving in ID | Stall (`BRANCH_OPERAND`) if the producer is in EX, or is a load. |
| EX, producer is a load | Stall (`LOAD_USE`), except a store's *data* register under `FULL` forwarding (forwarded to MEM) when it is not also the base register. |
| MEM, forwarding `EX_MEM_ONLY` | Stall (`RAW_NO_FORWARD`): no MEM/WB bypass. |
| otherwise | No stall. |

Register space tracked: 32 GPRs, HI, LO, one FP condition flag (`FCC`; the eight MIPS flags are
collapsed into one, which can only add dependences), 32 FPRs, CP0. Double-precision operands
occupy an even/odd FPR pair and both halves are tracked.

## 4. Control rules

A conditional branch, `j`, `jal`, `jr`, `jalr` *redirects* fetch when it resolves. With `R` the last
cycle of the resolution stage, the first instruction on the new path cannot enter IF before `R+1`:
`redirect[succ] = R + 1`, where `succ = i+1`, or `i+2` when the delay slot is present in the trace
(the slot executes either way and hides one cycle).

* **Conditional branches** resolve in the configured stage. `STALL` redirects on every branch;
  `PREDICT_NOT_TAKEN` only when taken; `ONE_BIT`/`TWO_BIT` only on a misprediction. Predictors are
  consulted and trained once per dynamic branch, in program order.
* **`j`, `jal`** carry their target in the instruction word, so they redirect after decode (resolve
  in ID) whatever the configured stage, and are never predicted: cost 1 cycle (0 with a delay slot).
* **`jr`, `jalr`** need a register value and resolve in the configured stage.
* A branch resolving in ID that is held by an operand hazard resolves in its *last* ID cycle.

## 5. Modelling choices a reader should know about

* `syscall` reads `$v0, $a0–$a3` and writes `$v0` (the result of every value-returning service). Results
  returned elsewhere (`$a0` for the random-number services, `$f0` for the FP services) are not modelled.
* `madd/maddu/msub/msubu` read HI/LO as well as write them.
* Wrong-path instructions are not simulated. A flush is drawn as labelled bubbles in the ID row for
  the cycles the front end is starved; the cycle count and its attribution are exact, the picture of
  *which* wrong-path instruction was fetched is not.
* Branch outcome is recovered from the PC of the next fetched instruction. A branch whose target is the
  very next instruction cannot be classified from the trace and is treated as taken.
* Instructions in a branch delay slot must not themselves be control transfers (undefined on real MIPS).
* Results describe the single dynamic path of one run.

## 6. How this specification is validated

`PipelineOracleDifferentialTest` implements §2–§4 a second time, from scratch, as closed-form
recurrences (the production engine used to be a cycle-stepping state machine and is now the
recurrences; the oracle is written separately), with register read/write sets supplied by the
program *generator* rather than by `InstructionInfo`. It runs random programs over every
configuration and compares per-instruction EX cycles, total cycles, stage continuity and cycle
accounting. See `EVALUATION.md`.
