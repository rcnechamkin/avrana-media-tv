#!/usr/bin/env bash
# Test, build, sign, check and publish the version in avrana/VERSION. Installed apps offer it the next time they open.
# Run it on the machine that has the signing key, from a clean checkout of a pushed commit.
#
#   avrana/release.sh KEYSTORE.jks PASSWORD_FILE
#
# Needs ANDROID_HOME (build-tools 36.0.0), JDK 21, and `gh` signed in with the read:packages scope.
set -euo pipefail
shopt -s extglob nullglob

REPO=rcnechamkin/avrana-media-tv
# The certificate installed apps are signed with. TVs refuse an update signed with any other key.
CERT=0b3b9e8d8b878f5bc67d8c496c6166decd2ba978bf8ade9dc01a7ec8b701e66b

die() { echo "Not released: $*" >&2; exit 1; }
[ $# -eq 2 ] || die "usage: avrana/release.sh KEYSTORE.jks PASSWORD_FILE"
[ -f "$1" ] && [ -f "$2" ] || die "the keystore or password file does not exist"
keystore="$(cd "$(dirname "$1")" && pwd)/$(basename "$1")"
passfile="$(cd "$(dirname "$2")" && pwd)/$(basename "$2")"
: "${ANDROID_HOME:?set ANDROID_HOME}"
cd "$(dirname "$0")/.."

version="$(tr -d '[:space:]' < avrana/VERSION)"
tag="avrana-v$version"
notes="avrana/release-notes/$version.md"
commit="$(git rev-parse HEAD)"
[ -f "$notes" ] || die "write $notes first"
[ -z "$(git status --porcelain)" ] || die "there are uncommitted changes"
gh api "repos/$REPO/commits/$commit" --silent || die "push this commit first"
published="$(gh api "repos/$REPO/releases/latest" --jq .tag_name)" || die "could not read the latest release"
latest="${published#avrana-v}"
[ "$latest" != "$version" ] && [ "$(printf '%s\n' "$latest" "$version" | sort -V | tail -1)" = "$version" ] ||
    die "$version is not newer than the published $latest; raise avrana/VERSION"

out=app/build/outputs/apk/avrana/release
rm -rf "$out"
gradle() {
    ORG_GRADLE_PROJECT_WholphinExtensionsUsername="$(gh api user --jq .login)" \
        ORG_GRADLE_PROJECT_WholphinExtensionsPassword="$(gh auth token)" \
        ./gradlew "$@"
}
gradle :app:testAvranaDebugUnitTest || die "the tests did not pass"
gradle :app:assembleAvranaRelease

dist="build/avrana-release/$version"
rm -rf "$dist"
mkdir -p "$dist"
for abi in arm64-v8a armeabi-v7a x86_64 universal; do
    if [ "$abi" = universal ]; then
        built=("$out/Wholphin-avrana-release-$version"-+([0-9]).apk) name=AvranaMediaTV-release.apk
    else
        built=("$out/Wholphin-avrana-release-$version"-*"-$abi.apk") name="AvranaMediaTV-release-$abi.apk"
    fi
    [ ${#built[@]} -eq 1 ] && [ -f "${built[0]}" ] || die "expected one $abi APK in $out"
    contents="$(unzip -l "${built[0]}")"
    for lib in libmpv libffmpegJNI libdav1dJNI; do
        grep -q "/$lib\.so" <<< "$contents" || die "$abi has no $lib; does gh have the read:packages scope?"
    done
    signed="$(bash avrana/sign-apk.sh "${built[0]}" "$dist/$name" "$keystore" "$passfile")"
    grep -qi "SHA-256 digest: $CERT" <<< "$signed" || die "wrong signing key; TVs would refuse this update"
    echo "Signed $name"
done
(cd "$dist" && sha256sum ./*.apk | sed 's|\./||' > SHA256SUMS.txt)

read -r -p "Publish v$version to everyone with the app? Type yes: " answer
[ "$answer" = yes ] || die "stopped; the signed APKs are in $dist"
# gh uploads every file before the release becomes visible, so apps never see half of it
gh release create "$tag" "$dist"/*.apk "$dist/SHA256SUMS.txt" --repo "$REPO" --target "$commit" \
    --title "v$version" --notes-file "$notes" --latest
echo "Published v$version."
