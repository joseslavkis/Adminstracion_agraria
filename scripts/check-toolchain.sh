#!/usr/bin/env bash
set -euo pipefail

fail() {
    echo "::error::$1" >&2
    exit 1
}

java_version="$(java -version 2>&1)"
grep -Eq 'version "21(\.|")' <<< "$java_version" || fail 'JDK 21 is required'
sdk=${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK}
[[ -x "$sdk/build-tools/36.0.0/apksigner" ]] || fail 'Missing Android Build Tools 36.0.0'
[[ -f "$sdk/platforms/android-37/android.jar" || -f "$sdk/platforms/android-37.0/android.jar" ]] ||
    fail 'Missing Android SDK Platform 37'

property() {
    local file=$1 key=$2
    [[ $(grep -Ec "^[[:space:]]*${key}[[:space:]]*[:=[:space:]]" "$file") == 1 ]] ||
        fail "Expected exactly one $key in $file"
    sed -nE "s/^[[:space:]]*${key}[[:space:]]*=[[:space:]]*//p" "$file" | sed -E 's/[[:space:]]+$//'
}

wrapper=gradle/wrapper/gradle-wrapper.properties
[[ $(property "$wrapper" distributionUrl) == 'https\://services.gradle.org/distributions/gradle-9.4.1-bin.zip' ]] ||
    fail 'Unexpected Gradle distribution'
[[ $(property "$wrapper" distributionSha256Sum) == 2ab2958f2a1e51120c326cad6f385153bb11ee93b3c216c5fccebfdfbb7ec6cb ]] ||
    fail 'Unexpected Gradle distribution checksum'

version_name=$(property gradle.properties appVersionName)
version_code=$(property gradle.properties appVersionCode)
pre='(0|[1-9][0-9]*|[0-9]*[A-Za-z-][0-9A-Za-z-]*)'
semver="^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)(-${pre}(\.${pre})*)?(\+[0-9A-Za-z-]+(\.[0-9A-Za-z-]+)*)?$"
[[ $version_name =~ $semver ]] || fail 'appVersionName must be SemVer'
[[ $version_code =~ ^[1-9][0-9]*$ ]] || fail 'appVersionCode must be a positive integer'
printf 'version_name=%s\nversion_code=%s\n' "$version_name" "$version_code"
