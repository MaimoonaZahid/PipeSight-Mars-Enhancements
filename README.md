# 🚀 PipeSight — MARS MIPS Enhancements
<p align="center">
  <img src="assets/pipesight-banner.jpg"
       width="100%"
       alt="PipeSight">
</p>### 🔍 See the Pipeline. Understand the Execution.

**An enhanced MIPS simulation experience built around instruction execution, pipeline flow, and processor-level understanding.**

</p>

---

## 🧠 About PipeSight

**PipeSight** is a project built around the MARS MIPS Assembly environment, focused on exploring, understanding, and enhancing MIPS instruction execution and processor pipeline concepts.

It bridges the gap between writing assembly code and understanding how instructions move through a processor's execution workflow, making low-level computer architecture concepts more approachable, observable, and easier to study.

> **Don't just execute instructions — understand what happens inside.**

---
## 🔬 PipeSight in Action

PipeSight visualizes MIPS instruction execution across the five pipeline stages, providing an interactive view of instruction flow, hazards, and performance.

![PipeSight Pipeline Analyzer](assets/analyzer.jpeg)

PipeSight provides an interactive, trace-driven view of MIPS pipeline execution, allowing you to explore instruction flow, hazards, and processor performance.

![PipeSight Demo](assets/Analyzer.GIF%20(1).gif)

### Key Capabilities

- **5-Stage Pipeline Visualization** — IF, ID, EX, MEM, WB
- **Cycle Navigation** — Explore execution cycle by cycle
- **Hazard Analysis** — Visualize load-use hazards
- **Forwarding Configuration** — Explore forwarding behavior
- **Branch Controls** — Configure branch resolution and policies
- **Performance Metrics** — Analyze cycles, CPI, and pipeline behavior
- **Interactive Analysis** — Animation, source attribution, and execution explanations
---
## ✨ Project Highlights

- ⚙️ **MIPS Execution** — Work with MIPS assembly programs and execution workflows.
- 🔬 **Pipeline Exploration** — Explore instruction progression through processor pipeline stages.
- 🧩 **Architecture Enhancements** — Extend the original MARS environment with additional project enhancements.
- 📚 **Learning-Oriented Design** — Make computer architecture and processor behavior easier to understand.
- 🧪 **Testing Support** — Includes project testing utilities and scripts.
- 🛠️ **Developer-Friendly Setup** — Organized source code, documentation, and execution scripts.

---

## 🏗️ System Architecture

The following diagram illustrates the high-level workflow of PipeSight.

```mermaid
flowchart TD
    A["📝 MIPS Assembly Program"] --> B["⚙️ PipeSight / MARS Environment"]
    B --> C["🔍 Instruction Processing"]
    C --> D["🧠 Execution & Pipeline Workflow"]
    D --> E["📊 Execution Results"]
    E --> F["📚 Analysis & Learning"]

    style A fill:#dbeafe,stroke:#2563eb,color:#111
    style B fill:#ede9fe,stroke:#7c3aed,color:#111
    style C fill:#fef3c7,stroke:#d97706,color:#111
    style D fill:#dcfce7,stroke:#16a34a,color:#111
    style E fill:#fce7f3,stroke:#db2777,color:#111
    style F fill:#e0f2fe,stroke:#0284c7,color:#111
```

---

## 🔄 MIPS Pipeline Overview

A processor pipeline divides instruction execution into stages, allowing multiple instructions to be processed at different stages simultaneously.

PipeSight helps you explore this instruction flow.

```mermaid
flowchart LR
    A["IF: Instruction Fetch"] --> B["ID: Instruction Decode"]
    B --> C["EX: Execute"]
    C --> D["MEM: Memory Access"]
    D --> E["WB: Write Back"]
```


| Stage | Name | Purpose |
|---|---|---|
| IF | Instruction Fetch | Fetches the instruction from memory |
| ID | Instruction Decode | Decodes the instruction and reads operands |
| EX | Execute | Performs operations or calculates addresses |
| MEM | Memory Access | Accesses data memory when required |
| WB | Write Back | Writes results to registers |

---

## 🔬 Instruction Execution Flow

```mermaid
flowchart TD
    A["Start Execution"] --> B["Fetch Instruction"]
    B --> C["Decode Instruction"]
    C --> D["Execute Operation"]
    D --> E{"Memory Operation?"}
    E -- Yes --> F["Access Memory"]
    E -- No --> G["Prepare Result"]
    F --> H["Write Back"]
    G --> H
    H --> I{"More Instructions?"}
    I -- Yes --> B
    I -- No --> J["Execution Complete"]

    style A fill:#dbeafe,stroke:#2563eb,color:#111
    style D fill:#ede9fe,stroke:#7c3aed,color:#111
    style E fill:#fef3c7,stroke:#d97706,color:#111
    style J fill:#dcfce7,stroke:#16a34a,color:#111
```

---

## 📂 Project Structure

```text
PipeSight/
│
├── MARS-MIPS/
│   ├── Source Code
│   ├── MARS Components
│   ├── Documentation
│   └── Pipeline / Enhancement Modules
│
├── mips1.asm
├── run_mars.bat
├── run_tests.sh
│
├── BUILDING.md
├── CHANGELOG.md
├── STUDY.md
├── .gitignore
│
└── README.md
```

---

## ⚡ Getting Started

### 1️⃣ Clone the Repository

```bash
git clone https://github.com/MaimoonaZahid/PipeSight-Mars-Enhancements.git
```

### 2️⃣ Navigate to the Project

```bash
cd PipeSight-Mars-Enhancements
```

### 3️⃣ Explore the Project

Review the build instructions:

```text
BUILDING.md
```

Explore project notes and learning material:

```text
STUDY.md
```

Review project changes:

```text
CHANGELOG.md
```

---

## ▶️ Running PipeSight

### Windows

Use the provided launcher:

```text
run_mars.bat
```

You can also open the MARS project files and assembly programs using the appropriate MARS environment.

### MIPS Assembly

The repository includes an example assembly program:

```text
mips1.asm
```

Open it within MARS and run it to explore MIPS program execution.

---

## 🧪 Testing

PipeSight includes a test script to help verify project functionality.

From an environment that supports Bash:

```bash
bash run_tests.sh
```

Review the output to check the test results.

---

## 🎯 Project Goals

- Strengthen understanding of MIPS architecture.
- Explore instruction processing and execution.
- Understand processor pipeline concepts.
- Improve the learning experience through simulation and experimentation.
- Extend the MARS environment through project enhancements.

---

## 🛠️ Technologies & Environment

| Technology | Purpose |
|---|---|
| MIPS Assembly | Low-level programming and instruction experimentation |
| MARS | MIPS assembly simulation environment |
| Java | Runtime environment for Java-based components |
| Shell / Batch Scripts | Automation, execution and testing |
| Git & GitHub | Version control and collaboration |

---

## 📖 Documentation

| File | Description |
|---|---|
| [`BUILDING.md`](BUILDING.md) | Build and setup instructions |
| [`STUDY.md`](STUDY.md) | Study notes and project learning material |
| [`CHANGELOG.md`](CHANGELOG.md) | Project changes and enhancements |

---

## 🌱 Why PipeSight?

Computer architecture is easier to understand when theoretical concepts become observable workflows.

PipeSight aims to make processor-level concepts less abstract by bringing together MIPS assembly, simulation, pipeline concepts, and hands-on experimentation in one project environment.

**From assembly instructions to processor insight.**

---

## 👩‍💻 Author

**Maimoona Zahid**

Computer Science Student | Developer | Interested in Computer Architecture, AI & Software Engineering

**Tehreem Saeed**

Computer Science Student | Developer | Interested in Computer Architecture, AI & Software Engineering

---

## ⭐ Support the Project

If you find PipeSight interesting, consider giving the repository a ⭐ on GitHub.

Explore it. Run it. Understand what's happening beneath the code.

---

<p align="center">

### 🚀 PipeSight

**See the Pipeline. Understand the Execution.**
## 📄 License

The original MARS software is distributed under the MIT License.
See [`MARS-MIPS/license.txt`](MARS-MIPS/license.txt) for the original license and copyright information.

Licensing terms for PipeSight's original enhancements are not yet separately specified.

</p>
