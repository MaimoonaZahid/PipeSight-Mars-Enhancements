#!/usr/bin/env bash
# Build everything into a temp dir and run all pipeline tests headlessly.
set -euo pipefail
cd "$(dirname "$0")"
OUT="$(mktemp -d)"
JAVAC="${JAVAC:-javac}"
( cd MARS-MIPS && $JAVAC -encoding UTF-8 -nowarn -d "$OUT/classes" @sources.txt )
cp MARS-MIPS/Config.properties MARS-MIPS/PseudoOps.txt MARS-MIPS/Settings.properties MARS-MIPS/Syscall.properties MARS-MIPS/*.xml "$OUT/classes/"
cp -r MARS-MIPS/images MARS-MIPS/help "$OUT/classes/"
cp -r MARS-MIPS/mars/simulator/pipeline/samples "$OUT/classes/mars/simulator/pipeline/"
$JAVAC -encoding UTF-8 -nowarn -cp "$OUT/classes" -d "$OUT/tests" MARS-MIPS/test/pipeline/*.java
for t in $(cd MARS-MIPS/test/pipeline && ls *Test.java | sed 's/.java//'); do
  java -Djava.awt.headless=true -cp "$OUT/classes:$OUT/tests" "test.pipeline.$t" 2>&1 | grep -v -E "INFO|prefs" | tail -3
done
rm -rf "$OUT"
