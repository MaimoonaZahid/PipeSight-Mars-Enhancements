# Visual Hazard Analyzer — Trace-Driven Pipeline Analysis

## What the analyzer does

Visual Hazard Analyzer is an analysis and teaching extension integrated into MARS. MARS assembles and executes a MIPS program; the analyzer records the instructions that actually execute and replays that dynamic trace through a configurable five-stage timing model:

- **IF** — Instruction Fetch
- **ID** — Instruction Decode / register read
- **EX** — Execute
- **MEM** — Memory access
- **WB** — Write Back

The result is a cycle-by-cycle pipeline schedule with hazard explanations, source-line attribution, configuration comparisons, and optional prediction-first learning activities.

**Important scope statement:** this is a trace-driven timing analyzer, not a cycle-stepped MIPS processor. The original MARS execution engine remains responsible for program execution. The pipeline schedule is computed after trace capture; it does not change the architectural execution order or execute instructions in parallel.

## Open the analyzer

1. Open or write a MIPS assembly program in MARS.
2. Assemble the program successfully.
3. Select **Run → Pipeline Analyzer** (keyboard shortcut: **Ctrl/Cmd+Shift+P**, where supported by the current MARS menu configuration).
4. Select **Analyze**. You can also choose a bundled program from **Samples**.
5. Submit the prediction-first activity if it is shown. The schedule and analysis tabs then become available.

## Configuration

The analyzer supports the following model settings:

- **Forwarding:** none, full forwarding, or EX/MEM-only forwarding.
- **Register-file timing:** whether WB writes are visible to ID reads in the first half-cycle.
- **Branch resolution:** ID, EX, or MEM stage.
- **Branch policy:** stall, predict-not-taken, one-bit predictor, or two-bit predictor.
- **Predictor table entries:** configurable table size.
- **Delay slot:** enable or disable MIPS branch-delay-slot modelling.
- **Theme:** switch the complete analyzer interface between light and dark palettes.

Changing a setting re-evaluates the recorded trace using the selected timing configuration. It does not rerun the source program for each configuration.

## Analysis views

- **Pipeline diagram:** cycle-by-cycle IF/ID/EX/MEM/WB schedule and visual stall/flush information.
- **Source attribution:** cycles lost grouped by source line, hazard category, producer lines, and counterfactual classification where available. Select a row to navigate to its source line in the MARS editor.
- **Design space:** compares supported pipeline configurations and their cycle/CPI outcomes; the table can be exported as CSV.
- **Why? Explanations:** lists detected hazard events, their consumer/producer context, detailed reasoning, data-flow stages, and optimization hints. Quiz mode can hide explanations.
- **Statistics:** total cycles, CPI, and cycle loss by hazard cause.
- **Study activity:** prediction-first questions and optional local JSONL logging. Logging is off unless explicitly enabled; export is user initiated.

## Bundled examples

The **Samples** menu includes:

- `array_sum_loop.asm` — load-use dependencies and loop control hazards.
- `array_sum_reordered.asm` — a manually reordered array-sum loop.
- `bubble_sort.asm` — mixed memory and control behaviour.
- `iterative_fibonacci.asm` — loop and data dependencies.
- `hazard_free_baseline.asm` — a simple baseline intended to avoid the modelled hazards.

## Build and test

From the repository root:

```bash
./run_tests.sh
```

On Windows, use:

```powershell
.\run_mars.bat
```

The test suite includes trace recorder, instruction metadata, hazard explanation, schedule timing, branch policy, forwarding, samples, prediction-first analysis, reordering advisor, UI composition, and study logger tests.

## Interpretation and limitations

- Results depend on the selected pipeline configuration and the dynamic path executed by the selected input.
- A trace only represents the path taken for that run; it does not automatically cover every possible branch path or input.
- The trace recorder has a configurable instruction cap. A trace marked as truncated must not be interpreted as a complete-program result.
- Floating point is modelled for register and condition-flag dependences (double-precision register pairs, one collapsed condition flag); FP unit latencies and multi-cycle multiply/divide are not modelled.
- `syscall` is modelled as writing `$v0` only; services that return a value elsewhere (`$a0`, `$f0`) are not tracked.
- Wrong-path instructions are not simulated (flushes are drawn as labelled bubbles; cycle counts and attribution are exact).
- Branch outcome is inferred from the next fetched PC, so a branch whose target is the next instruction is treated as taken.
- The exact model is specified in [`../docs/TIMING_MODEL.md`](../docs/TIMING_MODEL.md); how it was validated is in [`../EVALUATION.md`](../EVALUATION.md).
- Memory alias analysis is conservative when distinct base registers prevent proving that two accesses are disjoint.
- Memory addresses are available only when exposed by MARS during execution.
- Instruction reordering verification checks selected architectural state for the tested input; it is not a proof of equivalence for all inputs, external I/O, or nondeterministic system calls.
- Large traces can require substantial memory and may make analysis slower, especially when configuration comparisons and counterfactual attribution are enabled.

For implementation history and known corrections, see `CHANGELOG.md`. For the local study-data schema and privacy behaviour, see `STUDY.md`.


### Responsiveness on larger traces

Trace capture and the expensive analysis passes run in a background worker so the Swing interface can repaint and remain interactive. The UI displays a progress state and installs completed results on Swing's event thread. For traces larger than 50,000 dynamic instructions, the analyzer omits counterfactual hardware-removability checks and the 36-configuration design-space comparison; the selected-configuration schedule, source attribution, and explanations remain available. The schedule itself is still held in memory, so the one-million-instruction recording cap is not a promise that every machine can analyze a trace of that size.
