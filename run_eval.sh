#!/usr/bin/env bash
# Regenerate the evaluation tables of EVALUATION.md (Markdown on stdout).
set -euo pipefail
cd "$(dirname "$0")"
OUT="$(mktemp -d)"; trap 'rm -rf "$OUT"' EXIT
( cd MARS-MIPS && javac -encoding UTF-8 -nowarn -d "$OUT/classes" @sources.txt ) >&2
cp MARS-MIPS/Config.properties MARS-MIPS/PseudoOps.txt MARS-MIPS/Settings.properties \
   MARS-MIPS/Syscall.properties MARS-MIPS/*.xml "$OUT/classes/"
cp -r MARS-MIPS/images MARS-MIPS/help "$OUT/classes/"
cp -r MARS-MIPS/mars/simulator/pipeline/samples "$OUT/classes/mars/simulator/pipeline/"
javac -encoding UTF-8 -nowarn -cp "$OUT/classes" -d "$OUT/tests" MARS-MIPS/test/pipeline/EvaluationReport.java >&2
java -Djava.awt.headless=true -cp "$OUT/classes:$OUT/tests" test.pipeline.EvaluationReport 2>/dev/null
