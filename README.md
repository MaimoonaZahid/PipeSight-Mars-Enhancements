<p align="center">
  <img src="assets/pipesight-banner.jpg" width="100%" alt="PipeSight">
</p>

# PipeSight — a pipeline hazard analyzer for MARS

**See the pipeline. Understand the stalls.** PipeSight extends the [MARS](http://courses.missouristate.edu/kenvollmar/mars/)
MIPS simulator with a trace-driven five-stage pipeline analyzer built for teaching computer architecture:
it runs a student's program in MARS, replays the executed instructions through a configurable pipeline
model, and explains *why* every lost cycle was lost.

![PipeSight Pipeline Analyzer](assets/analyzer.jpeg)

![PipeSight demo](assets/analyzer-demo.gif)

## Features

| Capability | What you get |
|---|---|
| **Cycle-by-cycle pipeline diagram** | IF/ID/EX/MEM/WB for the instructions that actually executed, with stalls and flushes labelled by cause. |
| **Exact cycle attribution** | Every cycle beyond N+4 is charged to one cause (load-use, RAW without forwarding, branch operand, control flush) and to a source line and producer. The counts always sum to the total. |
| **Hazard explanations ("Why?")** | Plain-language account of each stall: which instruction, which register, which producer, and what would remove it. |
| **Configurable machine** | Forwarding (full / EX/MEM-only / none), register-file write timing, branch resolution in ID/EX/MEM, stall / predict-not-taken / 1-bit / 2-bit prediction, delay slot. |
| **Design-space sweep** | All 36 forwarding × resolution × policy combinations for the recorded trace, exportable as CSV. |
| **Counterfactual attribution** | For each stall, would removing a specific piece of hardware remove it? |
| **Predict-first exercises** | Students predict stall counts before seeing the answer; mismatches are matched against single-assumption "misconception" models (e.g. *assumes forwarding removes every stall*). |
| **Reordering advisor** | Finds a legal instruction reordering within a basic block that removes stalls, and verifies it by executing both versions in MARS and comparing final state. |
| **Opt-in local study logging** | Anonymous, local-only JSONL export for classroom studies; nothing is sent anywhere. |

PipeSight is a *timing analyzer over a recorded trace*, not a cycle-stepped processor: MARS still executes
the program, and results describe the one dynamic path that run took. A run that hit the instruction cap,
crashed, or stopped early is flagged **INCOMPLETE RUN** in the header.

## Quick start

Requires a **JDK 11+** (a JRE is not enough) and, for the GUI, a desktop session.

```bash
git clone https://github.com/MaimoonaZahid/PipeSight-Mars-Enhancements.git
cd PipeSight-Mars-Enhancements
./run_mars.sh            # Linux / macOS      (Windows: run_mars.bat)
```

In MARS: write or open a program → **Assemble** → **Run ▸ Pipeline Analyzer** (Ctrl/Cmd+Shift+P) →
**Analyze**, or pick a bundled program from **Samples**. Use the **Why? Explanations** tab for each stall, and the
configuration panel to change the machine and watch the diagram and CPI breakdown update.

## Testing

```bash
./run_tests.sh               # builds, runs the whole suite, exits non-zero on any failure
./run_tests.sh Oracle        # only test classes whose name contains "Oracle"
ORACLE_PROGRAMS=1000 ./run_tests.sh Oracle    # larger randomized run
```

Tests are plain Java `main` classes (no framework). GitHub Actions runs the suite on JDK 11, 17 and 21.
Besides unit and textbook-timing tests, the suite includes:

* a **differential test** comparing the timing model against an independently written reference on random
  programs (forward branches, counted loops, calls) over every configuration: 216,000 schedules, 0 mismatches;
* a **fuzz test** of the reordering advisor: every proposed reordering must leave final registers and memory
  identical when both versions run in MARS, and be strictly faster;
* **cross-layer consistency**: explanations, source attribution and statistics must account for exactly the
  same lost cycles for every sample under every configuration;
* **offscreen rendering** of the full analyzer in light and dark themes, for every sample and tab.

## How it works

```mermaid
flowchart LR
    A["MIPS program<br/>(MARS assembles & executes)"] --> B["DynamicTraceRecorder<br/>executed instructions,<br/>branch outcomes, addresses"]
    B --> C["InstructionInfo<br/>register / HI-LO / FP-flag<br/>reads & writes"]
    C --> D["PipelineSchedule<br/>exact IF/ID/EX/MEM/WB<br/>cycles for a PipelineConfig"]
    D --> E["Analyses<br/>attribution · explanations ·<br/>design space · predict-first ·<br/>reordering advisor"]
    E --> F["Swing UI in MARS"]
```

For each dynamic instruction `i`, with `F`, `D`, `X` the first cycle it occupies IF, ID and EX:

```
F[i] = max(D[i-1], redirect[i])        D[i] = max(F[i]+1, X[i-1])        X[i] = first cycle whose preceding ID cycle satisfies the data rules
```

MEM and WB follow EX back to back, so a hazard-free trace takes N+4 cycles. Every extra cycle is either a
front-end gap after a redirecting branch or one cycle spent waiting in ID for an operand, which is why
attribution is exact. `j`/`jal` redirect after decode; conditional branches and `jr`/`jalr` redirect in the
configured stage; a delay slot hides one cycle of any penalty. The implementation is
`mars/simulator/pipeline/model/PipelineSchedule.java`; its javadoc states the data-hazard rules.

## Repository layout

```text
MARS-MIPS/                    MARS 4.5.2 sources plus the pipeline package
  mars/simulator/pipeline/      recorder, instruction semantics, model, analyses, UI
  test/pipeline/                tests
assets/                       screenshots and banner
run_mars.sh / run_mars.bat    launchers
run_tests.sh                  build and test
```

## Limitations

A teaching model, by design:

* no caches, structural hazards, exceptions or multi-cycle multiply/divide;
* one dynamic path per run; wrong-path fetches are not simulated (flushes are drawn as labelled bubbles, but
  cycle counts and attribution are exact);
* branch outcomes are inferred from the next fetched PC, so a branch whose target is the next instruction is
  treated as taken;
* `syscall` is modelled as writing `$v0` only; floating point tracks register pairs and one collapsed
  condition flag, not FP unit latencies;
* programs that read input rely on MARS's own input handling; wait for "Trace ready" before analyzing again.

## Authors

**Maimoona Zahid** and **Tehreem Saeed**.

## License

The original MARS software is MIT-licensed by its authors; see [`MARS-MIPS/license.txt`](MARS-MIPS/license.txt).
PipeSight's additions are released under the MIT License ([`LICENSE`](LICENSE)).
