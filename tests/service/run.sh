#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
jar="${ANDROID_JAR:-${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}/platforms/android-36/android.jar}"
deps="${TEST_DEPS:-$PWD/../runtime/deps}"
if [ ! -f "$deps/robolectric-4.16.1.jar" ]; then
  echo "Download test dependencies first with (cd tests/runtime && python3 fetch.py get)." >&2
  exit 1
fi
if [ ! -f "$jar" ]; then
  echo "Set ANDROID_JAR to an Android SDK 36 android.jar." >&2
  exit 1
fi
classes="$(mktemp -d "${TMPDIR:-/tmp}/yiluliao-service.XXXXXXXX")"
trap 'rm -rf -- "$classes"' EXIT
# Compile the production service with local doubles. No APK, key or device is needed.
javac --release 17 -encoding UTF-8 -proc:none -d "$classes" -cp "$jar:$deps/*" \
  ServiceTest.java Stubs.java ../../app/src/main/java/dev/roadvoice/yiluliao/{ApiService,DriveService,ClickGate}.java
java -Djava.awt.headless=true --enable-native-access=ALL-UNNAMED -Xmx1250m \
  -Drobolectric.offline=true -Drobolectric.dependency.dir="$deps" -cp "$classes:$deps/*" \
  org.junit.runner.JUnitCore dev.roadvoice.yiluliao.ServiceTest
