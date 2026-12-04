#!/usr/bin/env bash
# Build PipeSight and run every pipeline test headlessly.
#
# Exit status is 0 only if every test class exits 0 AND prints its PASS line.
# Any failure prints the test's full output and makes the script exit non-zero,
# so it is safe to use in CI.
#
#   ./run_tests.sh                 run everything
#   ./run_tests.sh Oracle          run only test classes whose name contains "Oracle"
#   ORACLE_PROGRAMS=1000 ./run_tests.sh Oracle    longer randomized run
#   JAVAC=/path/to/javac ./run_tests.sh
set -uo pipefail
cd "$(dirname "$0")"

JAVAC="${JAVAC:-javac}"
if ! command -v "$JAVAC" >/dev/null 2>&1; then
  echo "error: '$JAVAC' not found. Install a JDK (11 or newer), or set JAVAC=/path/to/javac." >&2
  exit 2
fi

OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
FILTER="${1:-}"

echo "== Building MARS + PipeSight"
if ! ( cd MARS-MIPS && "$JAVAC" -encoding UTF-8 -nowarn -d "$OUT/classes" @sources.txt ) 2>"$OUT/build.log"; then
  cat "$OUT/build.log" >&2; echo "BUILD FAILED" >&2; exit 1
fi
cp MARS-MIPS/Config.properties MARS-MIPS/PseudoOps.txt MARS-MIPS/Settings.properties \
   MARS-MIPS/Syscall.properties MARS-MIPS/*.xml "$OUT/classes/"
cp -r MARS-MIPS/images MARS-MIPS/help "$OUT/classes/"
cp -r MARS-MIPS/mars/simulator/pipeline/samples "$OUT/classes/mars/simulator/pipeline/"
if ! "$JAVAC" -encoding UTF-8 -nowarn -cp "$OUT/classes" -d "$OUT/tests" MARS-MIPS/test/pipeline/*.java 2>"$OUT/tbuild.log"; then
  cat "$OUT/tbuild.log" >&2; echo "TEST BUILD FAILED" >&2; exit 1
fi

pass=0; fail=0; failed=()
echo "== Running tests"
for t in $(cd MARS-MIPS/test/pipeline && ls *Test.java | sed 's/\.java$//'); do
  [[ -n "$FILTER" && "$t" != *"$FILTER"* ]] && continue
  java -Djava.awt.headless=true \
       -Doracle.programs="${ORACLE_PROGRAMS:-120}" -Dfuzz.programs="${FUZZ_PROGRAMS:-150}" \
       -cp "$OUT/classes:$OUT/tests" "test.pipeline.$t" >"$OUT/$t.log" 2>&1
  rc=$?
  if [[ $rc -eq 0 ]] && grep -q "PASS" "$OUT/$t.log"; then
    printf '  PASS  %s\n' "$t"; pass=$((pass+1))
  else
    printf '  FAIL  %s (exit %s)\n' "$t" "$rc"; fail=$((fail+1)); failed+=("$t")
    grep -v -E "^(INFO|Picked up)|prefs" "$OUT/$t.log" | sed 's/^/        /' | head -60
  fi
done

echo "== $pass passed, $fail failed"
if [[ $((pass+fail)) -eq 0 ]]; then echo "no tests matched '$FILTER'" >&2; exit 2; fi
[[ $fail -eq 0 ]] || { echo "Failed: ${failed[*]}" >&2; exit 1; }
