 <p align="center">
  <img src="assets/pipesight-banner.jpg" width="100%" alt="PipeSight">
</p>

# PipeSight — a pipeline hazard analyzer for MARS

**See the pipeline. Understand the stalls.** PipeSight extends the [MARS](http://courses.missouristate.edu/kenvollmar/mars/) MIPS simulator with a trace-driven five-stage pipeline analyzer built for teaching computer architecture: it runs a student's program in MARS, replays the executed instructions through a configurable pipeline model, and explains *why* every lost cycle was lost.

![PipeSight Pipeline Analyzer](assets/analyzer.jpeg)

![PipeSight demo](assets/PipeSight-demo.gif)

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

PipeSight is a *timing analyzer over a recorded trace*, not a cycle-stepped processor: MARS still executes the program, and results describe the one dynamic path that run took. A run that hit the instruction cap, crashed, or stopped early is flagged **INCOMPLETE RUN** in the header.

## Quick start

Requires a **JDK 11+** (a JRE is not enough) and, for the GUI, a desktop session.

```bash
git clone https://github.com/MaimoonaZahid/PipeSight-Mars-Enhancements.git
cd PipeSight-Mars-Enhancements
./run_mars.sh            # Linux / macOS      (Windows: run_mars.bat)
```

In MARS: write or open a program → **Assemble** → **Run ▸ Pipeline Analyzer** (Ctrl/Cmd+Shift+P) → **Analyze**, or pick a bundled program from **Samples**. Use the **Why? Explanations** tab for each stall, and the configuration panel to change the machine and watch the diagram and CPI breakdown update.

## Testing

```bash
./run_tests.sh               # builds, runs the whole suite, exits non-zero on any failure
./run_tests.sh Oracle        # only test classes whose name contains "Oracle"
ORACLE_PROGRAMS=1000 ./run_tests.sh Oracle    # larger randomized run
```

Tests are plain Java `main` classes (no framework). GitHub Actions runs the suite on JDK 11, 17 and 21. Besides unit and textbook-timing tests, the suite includes:

- a **differential test** comparing the timing model against an independently written reference on random programs (forward branches, counted loops, calls) over every configuration: 216,000 schedules, 0 mismatches;
- a **fuzz test** of the reordering advisor: every proposed reordering must leave final registers and memory identical when both versions run in MARS, and be strictly faster;
- **cross-layer consistency**: explanations, source attribution and statistics must account for exactly the same lost cycles for every sample under every configuration;
- **offscreen rendering** of the full analyzer in light and dark themes, for every sample and tab.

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

```text
F[i] = max(D[i-1], redirect[i])        D[i] = max(F[i]+1, X[i-1])        X[i] = first cycle whose preceding ID cycle satisfies the data rules
```

MEM and WB follow EX back to back, so a hazard-free trace takes N+4 cycles. Every extra cycle is either a front-end gap after a redirecting branch or one cycle spent waiting in ID for an operand, which is why attribution is exact. `j`/`jal` redirect after decode; conditional branches and `jr`/`jalr` redirect in the configured stage; a delay slot hides one cycle of any penalty. The implementation is `mars/simulator/pipeline/model/PipelineSchedule.java`; its javadoc states the data-hazard rules.

## System Architecture

The following diagram illustrates how PipeSight transforms an executed MIPS program into detailed pipeline analysis and visual feedback.

```mermaid
flowchart TD
    A(["🚀 MIPS Assembly Program"]) --> B["MARS Simulator<br/>Assemble and Execute"]

    B --> C["DynamicTraceRecorder<br/>Capture executed instructions,<br/>branch outcomes and memory addresses"]

    C --> D["InstructionInfo<br/>Identify register reads and writes,<br/>HI/LO and floating-point dependencies"]

    D --> E["PipelineSchedule<br/>Generate exact IF · ID · EX · MEM · WB cycles<br/>using the selected PipelineConfig"]

    E --> F["Pipeline Analysis Engine"]

    F --> G["Hazard Detection<br/>RAW · Load-Use · Branch Dependencies"]
    F --> H["Cycle Attribution<br/>Identify the cause of every lost cycle"]
    F --> I["Design-Space Exploration<br/>Compare forwarding and branch policies"]
    F --> J["Instruction Reordering Advisor<br/>Find and verify faster instruction sequences"]

    G --> K["Analysis Results"]
    H --> K
    I --> K
    J --> K

    K --> L["Pipeline Visualization<br/>Cycle-by-cycle diagram with stalls and flushes"]

    L --> M["MARS Swing User Interface"]

    M --> N(["📊 Interactive Pipeline Analysis"])

    classDef start fill:#16324F,stroke:#38BDF8,color:#FFFFFF,stroke-width:2px
    classDef process fill:#E0F2FE,stroke:#0284C7,color:#0C2942,stroke-width:1.5px
    classDef engine fill:#DBEAFE,stroke:#2563EB,color:#172554,stroke-width:2px
    classDef analysis fill:#F3E8FF,stroke:#9333EA,color:#3B0764,stroke-width:1.5px
    classDef result fill:#DCFCE7,stroke:#16A34A,color:#14532D,stroke-width:2px

    class A,N start
    class B,C,D,E process
    class F engine
    class G,H,I,J analysis
    class K,L,M result

    linkStyle default stroke:#64748B,stroke-width:1.5px
```

## Pipeline Execution Flow

The following diagram illustrates how PipeSight schedules instructions, detects hazards, records stalls and generates pipeline analysis results.

```mermaid
flowchart TD
    A(["Start Analysis"]) --> B["Read Recorded Dynamic Trace"]

    B --> C["Identify Instruction Dependencies<br/>Register reads, writes and control flow"]

    C --> D["Load Pipeline Configuration<br/>Forwarding, branch policy and delay slot"]

    D --> E["Schedule Instructions<br/>IF → ID → EX → MEM → WB"]

    E --> F{"Data or Control Hazard?"}

    F -->|Yes| G["Determine Required Stall or Flush"]
    F -->|No| H["Continue Pipeline"]

    G --> I["Record Stall Cause<br/>Instruction, register and producer"]
    I --> H

    H --> J{"More Instructions?"}

    J -->|Yes| E
    J -->|No| K["Calculate Cycles and CPI"]

    K --> L["Generate Explanations<br/>Attribution and Analysis Results"]

    L --> M["Display Pipeline Diagram<br/>and Performance Statistics"]

    M --> N(["End Analysis"])
```

## Repository layout

```text
MARS-MIPS/                    MARS 4.5.2 sources plus the pipeline package
  mars/simulator/pipeline/    recorder, instruction semantics, model, analyses, UI
  test/pipeline/              tests
assets/                       screenshots and banner
run_mars.sh / run_mars.bat    launchers
run_tests.sh                  build and test
```

## Limitations

- Wrong-path instructions are shown but never executed.
- Caches and the TLB block the pipeline in order, so there are no hit-under-miss caches, page faults or DRAM timing.
- Exceptions are synchronous and precise only.
- Unknown syscall services use the conservative register model.
- Input comes from MARS's own prompts unless you use the Input… button.

## Authors

**Maimoona Zahid**

COMSATS University Islamabad

**Tehreem Saeed**

COMSATS University Islamabad

## License

The original MARS software is MIT-licensed by its authors; see [`MARS-MIPS/license.txt`](MARS-MIPS/license.txt).

PipeSight's additions are released under the MIT License ([`LICENSE`](LICENSE)).
