#!/usr/bin/env bash
# Sign an unsigned release APK from `./gradlew :app:assembleAvranaRelease`.
# Keys never live in this repository: pass the keystore and a file holding its password.
#
#   avrana/sign-apk.sh UNSIGNED.apk OUT.apk KEYSTORE.jks PASSWORD_FILE [ALIAS]
#
# Needs ANDROID_HOME (build-tools 36.0.0) and a JDK on PATH or JAVA_HOME.
set -euo pipefail

in="$1" out="$2" keystore="$3" passfile="$4" alias="${5:-avrana-dev}"
tools="${ANDROID_HOME:?set ANDROID_HOME}/build-tools/36.0.0"
ext=""
case "$(uname -s)" in
    MINGW* | MSYS* | CYGWIN*)
        ext=".bat"
        # Git Bash does not translate paths inside "file:..." arguments
        passfile="$(cygpath -m "$passfile")"
        ;;
esac

"$tools/apksigner$ext" sign \
    --ks "$keystore" --ks-key-alias "$alias" \
    --ks-pass "file:$passfile" \
    --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true --v4-signing-enabled false \
    --out "$out" "$in"
"$tools/apksigner$ext" verify --verbose --print-certs "$out"
