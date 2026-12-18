#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
jar="${ANDROID_JAR:-${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}/platforms/android-36/android.jar}"
out="${OUT_DIR:-$PWD/../../build}"
deps="${TEST_DEPS:-$PWD/deps}"
if [ ! -e "$deps/robolectric-4.16.1.jar" ]; then
  echo "Download test dependencies separately with python3 fetch.py get." >&2
  exit 1
fi
extra="$(cat "$out/latest")/app.jar:${RTC_DIR:-$out/rtc}/classes.jar"
manifest="$PWD/../../app/src/main/AndroidManifest.xml"
mkdir -p smoke/com/android/tools
printf "android_custom_package=dev.roadvoice.yiluliao\nandroid_merged_manifest=%s\nandroid_resource_apk=%s\n" "$manifest" "$out/YiluLiao.apk" > smoke/com/android/tools/test_config.properties
javac --release 17 -encoding UTF-8 -proc:none -d smoke -cp "$jar:$extra:$deps/*" CheckRuntime.java Check.java
java -Djava.awt.headless=true --enable-native-access=ALL-UNNAMED -Xmx1600m -Drobolectric.offline=true -Drobolectric.dependency.dir="$deps" -Drobolectric.graphicsMode=NATIVE -cp "smoke:$extra:$deps/*" org.junit.runner.JUnitCore inspect.CheckRuntime dev.roadvoice.yiluliao.Check
