# Changelog

## Correctness review fixes

Model (`PipelineSchedule`): STALL now charges every branch (it was identical to predict-not-taken);
1-/2-bit predictors are consulted and trained on every conditional branch (not-taken branches were
skipped, so the predictors never learned); j/jal cost 1 cycle and are not predicted; delay slot hides
one penalty cycle and survives a flush (it was squashed, and ignored for EX/MEM resolution);
branch-in-ID operand hazards now exist for NONE and EX_MEM_ONLY forwarding (there were none);
only the youngest in-flight writer of a register counts (stale writers caused false stalls);
`regFileWritesFirstHalf` is honored in every forwarding mode (it was NONE-only); a branch is resolved
even in a cycle where a younger instruction data-stalls (penalty + predictor update were skipped); the
load-use bubble is drawn in the cycle after the producer's EX, and the producer no longer vanishes from EX.
Recorder: `TraceResult.delayedBranching` (MARS only flags delay slots after *taken* branches).
Attribution: alternatives are simulated once, not once per stall (quadratic); a worse configuration can no
longer "remove" a stall by relabeling it. Design space: delay-slot rows only for delayed traces.
Advisor: `sdc1`/`ldc1` are 8 bytes wide (were 4, allowing an unsafe reorder); `verify(MIPSprogram,MIPSprogram)`
ran the second-assembled program twice (the assembler clears global memory) and always reported
equivalence; replaced by `verifySources(File, File, cap)`, which also compares HI/LO and FP registers.
Build: `sources.txt` had absolute `C:\Users\...` paths; upstream Latin-1 files converted to UTF-8 so the documented
`-encoding UTF-8` works; `run_mars.bat` stages images/help/samples; `run_tests.sh` added.
Tests: `PipelineGroundTruthTest` (hand-computed cycle counts); `HazardExplainerTest` and
`PipelineAnalysisFeaturesTest` updated where they encoded the old behavior.

## Research pipeline analyzer

### Added

Top-level files:

- `.gitignore`
- `BUILDING.md`
- `STUDY.md`
- `CHANGELOG.md`

Pipeline implementation:

- `MARS-MIPS/mars/simulator/pipeline/DynamicTraceRecorder.java`
- `MARS-MIPS/mars/simulator/pipeline/InstructionInfo.java`
- `MARS-MIPS/mars/simulator/pipeline/RegSet.java`
- `MARS-MIPS/mars/simulator/pipeline/PipelineDiagramPanel.java`
- `MARS-MIPS/mars/simulator/pipeline/ResearchPipelineDialog.java`
- `MARS-MIPS/mars/simulator/pipeline/ResearchPipelinePane.java`
- `MARS-MIPS/mars/simulator/pipeline/StudyLogger.java`
- `MARS-MIPS/mars/simulator/pipeline/model/PipelineAttribution.java`
- `MARS-MIPS/mars/simulator/pipeline/model/PipelineConfig.java`
- `MARS-MIPS/mars/simulator/pipeline/model/PipelineDesignSpace.java`
- `MARS-MIPS/mars/simulator/pipeline/model/PipelineSchedule.java`
- `MARS-MIPS/mars/simulator/pipeline/model/PipelineStage.java`
- `MARS-MIPS/mars/simulator/pipeline/model/PipelineStatistics.java`
- `MARS-MIPS/mars/simulator/pipeline/model/PredictFirstAnalyzer.java`
- `MARS-MIPS/mars/simulator/pipeline/model/ReorderingAdvisor.java`
- `MARS-MIPS/mars/simulator/pipeline/model/StallCause.java`

Tests and fixtures:

- `MARS-MIPS/test/pipeline/BuildSmokeTest.java`
- `MARS-MIPS/test/pipeline/InstructionInfoTest.java`
- `MARS-MIPS/test/pipeline/DynamicTraceRecorderTest.java`
- `MARS-MIPS/test/pipeline/PipelineScheduleTest.java`
- `MARS-MIPS/test/pipeline/PipelineTextbookTimingTest.java`
- `MARS-MIPS/test/pipeline/ResearchPipelinePaneTest.java`
- `MARS-MIPS/test/pipeline/PipelineAnalysisFeaturesTest.java`
- `MARS-MIPS/test/pipeline/ReorderingAdvisorTest.java`
- `MARS-MIPS/test/pipeline/PredictFirstAnalyzerTest.java`
- `MARS-MIPS/test/pipeline/StudyLoggerTest.java`
- `MARS-MIPS/test/fixtures/straight_line.asm`
- `MARS-MIPS/test/fixtures/loop_5.asm`
- `MARS-MIPS/test/fixtures/taken_branch.asm`
- `MARS-MIPS/test/fixtures/not_taken_branch.asm`
- `MARS-MIPS/test/fixtures/jal_jr.asm`
- `MARS-MIPS/test/fixtures/delay_slot.asm`
- `MARS-MIPS/test/fixtures/reorder_load_use.asm`
- `MARS-MIPS/test/fixtures/store_load_alias.asm`

Earlier pipeline examples and notes:

- `MARS-MIPS/README-PIPELINE.md`
- `MARS-MIPS/pipeline_examples/branch_hazard.s`
- `MARS-MIPS/pipeline_examples/load_use_hazard.s`
- `MARS-MIPS/pipeline_examples/raw_hazard.s`

### Changed

- `run_mars.bat`: stages MARS property, pseudo-op, and XML runtime resources
  into the class directory before launching.
- `MARS-MIPS/sources.txt`: includes the pipeline implementation sources.
- `MARS-MIPS/mars/venus/VenusUI.java`: switches the menu entry to the research
  pipeline dialog.
- `MARS-MIPS/.gitignore`: adds generated Java/build exclusions.
- Legacy pipeline source files retain their original names and APIs while the
  new analyzer is introduced alongside them.

### Deprecated, not deleted

The following legacy classes are annotated `@Deprecated` and remain available
for compatibility:

- `MARS-MIPS/mars/simulator/pipeline/PipelineSimulator.java`
- `MARS-MIPS/mars/simulator/pipeline/HazardDetector.java`
- `MARS-MIPS/mars/simulator/pipeline/ForwardingUnit.java`
- `MARS-MIPS/mars/simulator/pipeline/PipelineAnalyzerTool.java`
- `MARS-MIPS/mars/simulator/pipeline/PipelineDialog.java`
- `MARS-MIPS/mars/simulator/pipeline/PipelinePane.java`
- `MARS-MIPS/mars/simulator/pipeline/PipelineVisualPanel.java`

No files were deleted and no Git history was rewritten. Existing tracked
compiled `.class` files and unrelated working-tree changes were left in place.

## Known limitations

- Instruction semantics are explicit for the MARS basic-instruction table,
  including GPRs, HI/LO, selected CP0/CP1 transfers, loads/stores, branches,
  jumps, and `syscall`. Unclassified or less-common coprocessor/FPU operations
  are conservative/unsupported rather than inferred from operand positions.
- Dynamic recording has a configurable instruction cap, defaulting to
  1,000,000. A capped execution returns `truncated=true`; it is not treated as
  a complete program trace.
- Effective memory addresses are recorded only when MARS exposes the access
  through its memory observer. Static reordering uses conservative aliasing:
  memory operations remain ordered unless same-base constant ranges are
  provably non-overlapping. Different base registers are not assumed distinct.
- Reordering verification requires separately assembled original and candidate
  programs using the same inputs. It compares final registers and final bytes
  touched by stores; it does not prove equivalence for unobserved external I/O
  or nondeterministic syscall behavior.
- Large-trace rendering is windowed; the full schedule is still computed in
  memory. Very large traces may therefore require more heap than the diagram
  itself displays.
- The source list is path-sensitive in the original MARS layout. A checkout at
  another path should regenerate `MARS-MIPS/sources.txt` using the command in
  `BUILDING.md` before compiling.
- Compilation emits numerous pre-existing Java deprecation warnings from the
  upstream MARS codebase.

## 2026-11-19 — Analyzer interface and documentation polish

- Fixed the dark-theme toggle so it updates the full analyzer interface (configuration controls, tables, tabs, and explanation panels), not only the pipeline diagram.
- Improved spacing and sizing of the pipeline configuration panel.
- Added tooltips to the pipeline configuration controls to clarify their effect.
- Added a headless UI regression check for dark/light theme switching.
- Rewrote `README-PIPELINE.md` to describe the current trace-driven architecture, available views and settings, sample programs, test workflow, and known limitations. Explicitly distinguishes post-execution trace analysis from a cycle-stepped pipelined processor.


## 2026-11-19 — Responsive large-trace analysis

- Moved dynamic trace capture to a `SwingWorker`, keeping the MARS window responsive while a program executes for trace collection.
- Moved schedule generation, source-line attribution, counterfactual analysis, design-space comparison, and hazard explanation generation off the Swing Event Dispatch Thread.
- Kept Swing table, diagram, and label updates on the Event Dispatch Thread by installing completed results through `loadPrepared`.
- Added an indeterminate progress indicator and status text during trace capture and recalculation.
- For traces above 50,000 instructions, counterfactual classification and the multi-configuration design-space comparison are skipped to avoid multiplying the work and memory cost; the main schedule, attribution, and explanations are still computed in the background.
- Configuration changes recalculate from the same recorded trace without rerunning the MIPS program.
