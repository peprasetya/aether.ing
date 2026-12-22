#!/usr/bin/env bash
# Tests Aether as build.sh left it in build/ (run that first). Nothing is needed besides Java, and for the browser
# tests Node 22+ and Chrome ($CHROME names its program when it is not google-chrome).
#
#   ./test.sh                  all
#   ./test.sh unit             the Java classes only
#   ./test.sh browser [name]   the browser tests, or those whose name contains the word
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"

if [ ! -d build/classes ]; then
  echo "run ./build.sh first"
  exit 1
fi
CP="build/classes:$(ls build/war/WEB-INF/lib/*.jar 2>/dev/null | tr '\n' ':')"
rm -rf build/test-classes
mkdir -p build/test-classes
find src/test/java -name '*.java' > build/tests.txt
javac -encoding UTF-8 -nowarn -Xlint:-options -cp "$CP" -d build/test-classes @build/tests.txt

what="${1:-all}"
status=0
if [ "$what" = "all" ] || [ "$what" = "unit" ]; then
  echo "unit tests"
  java -cp "build/test-classes:$CP" ing.aether.test.UnitTests || status=1
fi
if [ "$what" = "all" ] || [ "$what" = "browser" ]; then
  echo "browser tests"
  node src/test/browser/run.mjs "${2:-}" || status=1
fi
exit $status
