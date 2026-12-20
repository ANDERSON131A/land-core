#!/bin/sh
# Local verification (replaces hosted CI, see docs/decisions/README.md D12):
# spec data check, full build with tests and the module dependency check,
# then a sha256 manifest of the produced JARs.
set -e
cd "$(dirname "$0")/.."

# A JAVA_HOME pointing at a removed JDK breaks Gradle even when a valid java
# is on PATH; fall back to PATH in that case.
if [ -n "$JAVA_HOME" ] && [ ! -x "$JAVA_HOME/bin/java" ]; then
    echo "JAVA_HOME is invalid ($JAVA_HOME), using java from PATH" >&2
    unset JAVA_HOME
fi

# Pick the first interpreter that actually runs: the Windows python3 alias is
# often a Store stub that exists but cannot execute.
if py -3 -c "" >/dev/null 2>&1; then
    python_cmd="py -3"
elif python3 -c "" >/dev/null 2>&1; then
    python_cmd=python3
elif python -c "" >/dev/null 2>&1; then
    python_cmd=python
else
    echo "no working Python 3 found (need 3.10+)" >&2
    exit 1
fi

$python_cmd tools/check_plan.py
./gradlew --no-daemon build checkModuleDeps portableZip
$python_cmd tools/check_distribution.py

mkdir -p build/manifest
find . -path '*/build/libs/*.jar' -type f -exec sha256sum {} \; | sort -k2 > build/manifest/artifacts-manifest.txt
echo "JAR manifest written to build/manifest/artifacts-manifest.txt"
cat build/manifest/artifacts-manifest.txt
