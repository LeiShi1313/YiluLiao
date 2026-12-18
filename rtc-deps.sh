#!/bin/bash
# Download the pinned native WebRTC build, verify it and extract only this app's ABI.
set -euo pipefail
out=${1:?Pass an absolute dependency directory}
[[ $out = /* ]] || { echo 'Absolute directory required' >&2; exit 1; }
version=150.7871.10
digest=a7fce0bd117e52e7dcf5f89a8a706ff4b7c03fb54f496fb404a03f87b215e343
aar=android-$version.aar
mkdir -p "$out/lib/arm64-v8a"
cd "$out"
if [[ ! -f $aar ]]; then
  curl --proto '=https' --proto-redir '=https' -fsSL --retry 2 --max-time 180 \
    "https://repo.maven.apache.org/maven2/io/github/webrtc-sdk/android/$version/$aar" -o "$aar.part"
  printf '%s  %s\n' "$digest" "$aar.part" | shasum -a 256 -c -
  mv "$aar.part" "$aar"
fi
printf '%s  %s\n' "$digest" "$aar" | shasum -a 256 -c -
unzip -p "$aar" classes.jar > classes.jar
unzip -p "$aar" jni/arm64-v8a/libjingle_peerconnection_so.so > lib/arm64-v8a/libjingle_peerconnection_so.so
