#!/usr/bin/env bash
# Build (if needed) and launch MARS with the PipeSight pipeline analyzer on Linux/macOS.
# Requires a JDK 11+ and a desktop session (the GUI needs a display).
set -euo pipefail
cd "$(dirname "$0")"
OUT="build/classes"
if [[ ! -f "$OUT/Mars.class" || -n "$(find MARS-MIPS/mars MARS-MIPS/Mars.java -newer "$OUT/Mars.class" -name '*.java' -print -quit)" ]]; then
  echo "Compiling..."
  mkdir -p "$OUT"
  ( cd MARS-MIPS && javac -encoding UTF-8 -nowarn -d "../$OUT" @sources.txt )
  cp MARS-MIPS/Config.properties MARS-MIPS/PseudoOps.txt MARS-MIPS/Settings.properties \
     MARS-MIPS/Syscall.properties MARS-MIPS/*.xml "$OUT/"
  cp -r MARS-MIPS/images MARS-MIPS/help "$OUT/"
  cp -r MARS-MIPS/mars/simulator/pipeline/samples "$OUT/mars/simulator/pipeline/"
fi
exec java -cp "$OUT" Mars "$@"
