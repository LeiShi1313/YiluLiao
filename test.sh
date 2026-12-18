#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
target=build/click-tests
mkdir -p "$target"
pkg=dev/roadvoice/yiluliao
javac --release 17 -d "$target" "app/src/main/java/$pkg/ClickGate.java" "tests/$pkg/ClickGateTest.java"
java -cp "$target" dev.roadvoice.yiluliao.ClickGateTest
