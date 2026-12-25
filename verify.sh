#!/usr/bin/env bash
# Offline JDK-only build. MongoDB and H2 integration tests run through Gradle.
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p build
classes=$(mktemp -d build/compile.XXXXXX)
trap 'rm -rf "$classes"' EXIT
sources=()
while IFS= read -r -d '' path; do sources+=("$path"); done < <(find src/main/java -name '*.java' -print0)
if command -v javac >/dev/null; then
    javac --release 17 -d "$classes" "${sources[@]}"
else
    # A reduced Java image may include the compiler module without its launcher
    # or the ct.sym archive required for --release.
    java -m jdk.compiler/com.sun.tools.javac.Main -source 17 -target 17 -d "$classes" "${sources[@]}"
fi
rm -rf build/selfcheck
mv "$classes" build/selfcheck
java -cp build/selfcheck in.simplifymoney.ledgersync.SelfCheck "$@"
