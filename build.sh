#!/bin/bash
# JDK 17, Android SDK Platform 36, Build Tools 36.0.0 and zip. First run fetches a pinned AAR.
set -euo pipefail
cd "$(dirname "$0")"
tools="${TOOLS:-${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}/build-tools/36.0.0}"
android="${ANDROID_JAR:-${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}/platforms/android-36/android.jar}"
dir="${OUT_DIR:-$PWD/build}"
src=app/src/main
if [[ ! -x "$tools/aapt2" || ! -f "$android" ]]; then
  echo "Set ANDROID_HOME, or both ANDROID_JAR and TOOLS, before building." >&2; exit 1
fi
mkdir -p "$dir"
dir=$(cd "$dir" && pwd)
rtc="${RTC_DIR:-$dir/rtc}"
bash rtc-deps.sh "$rtc"
b=$(mktemp -d "$dir/run.XXXXXXXX")
mkdir -p "$b"/{gen,classes,dex}
mkdir -p "$b/assets"
cp THIRD_PARTY_NOTICES.md "$b/assets/"
"$tools/aapt2" compile --dir "$src/res" -o "$b/res.zip"
"$tools/aapt2" link -o "$b/base.apk" -I "$android" --manifest "$src/AndroidManifest.xml" --java "$b/gen" -A "$b/assets" "$b/res.zip"
javac -encoding UTF-8 -source 8 -target 8 -bootclasspath "$android:$tools/core-lambda-stubs.jar" -classpath "$rtc/classes.jar" -d "$b/classes" "$src"/java/dev/roadvoice/yiluliao/*.java "$b"/gen/dev/roadvoice/yiluliao/R.java
jar cf "$b/app.jar" -C "$b/classes" .
"$tools/d8" --min-api 29 --lib "$android" --output "$b/dex" "$b/app.jar" "$rtc/classes.jar"
(cd "$b/dex" && zip -X -q -0 "$b/base.apk" classes.dex)
(cd "$rtc" && zip -X -q -6 "$b/base.apk" lib/arm64-v8a/libjingle_peerconnection_so.so)
"$tools/zipalign" -f 4 "$b/base.apk" "$b/aligned.apk"
store="$dir/signing"
mkdir -p "$store"
chmod 700 "$store"
# Keep the same signing identity on updates. Never replace a partial key pair.
if [[ -f "$store/test.p12" ]]; then
  keyfile="$store/test.p12"
else
  keyfile="$store/yiluliao.p12"
fi
if [[ ! -f "$keyfile" ]]; then
  if [[ -e "$store/password" ]]; then
    echo "Missing signing key. Restore your keystore before building an update." >&2; exit 1
  fi
  (umask 077 && openssl rand -hex 24 > "$store/password")
  (umask 077 && keytool -genkeypair -noprompt -alias yiluliao -dname "CN=YiluLiao" -keyalg RSA -keysize 3072 -validity 3650 -storetype PKCS12 -keystore "$keyfile" -storepass:file "$store/password")
fi
"$tools/apksigner" sign --ks "$keyfile" --ks-pass "file:$store/password" --v4-signing-enabled false --out "$b/YiluLiao.apk" "$b/aligned.apk"
"$tools/apksigner" verify --verbose "$b/YiluLiao.apk"
"$tools/zipalign" -c 4 "$b/YiluLiao.apk"
cp "$b/YiluLiao.apk" "$dir/YiluLiao.apk"
printf '%s\n' "$b" > "$dir/latest"
echo "APK: $dir/YiluLiao.apk"
