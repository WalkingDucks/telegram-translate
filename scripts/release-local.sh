#!/usr/bin/env bash
# Build, sign, check and publish a fork release from this Mac (no GitHub Actions).
#
#   scripts/release-local.sh v13.1.1-f1
#   TT_DRY_RUN=1 scripts/release-local.sh v13.1.1-f1   # build and check only
#
# Reads ~/.config/telegram-translate/keystore.properties (storeFile, storePassword, keyAlias,
# keyPassword) and, if present, api.properties (apiId, apiHash). Secrets are passed to Gradle
# through the environment and are never printed. See docs/UPDATES.md.
set -euo pipefail

TAG="${1:-}"
CONFIG_DIR="${TT_CONFIG_DIR:-$HOME/.config/telegram-translate}"
REMOTE="${TT_REMOTE:-private}"
GH_REPO="${TT_GH_REPO:-WalkingDucks/telegram-translate}"
export JAVA_HOME="${JAVA_HOME_OVERRIDE:-$HOME/Library/Java/JavaVirtualMachines/jbr-21.0.11/Contents/Home}"
BUILD_VARS="TMessagesProj/src/main/java/org/telegram/messenger/BuildVars.java"

die() { echo "error: $*" >&2; exit 1; }

# Prints the value of key $2 in properties file $1 (first match, trailing whitespace and CR
# trimmed, as Gradle's forkProp does).
prop() { sed -n "s/^[[:space:]]*$2[[:space:]]*=[[:space:]]*//p" "$1" | head -n 1 | sed 's/[[:space:]]*$//'; }

cd "$(git rev-parse --show-toplevel)"

# --- Tag and version -------------------------------------------------------------------
VERSION_NAME="$(prop gradle.properties APP_VERSION_NAME)"
VERSION_CODE="$(prop gradle.properties APP_VERSION_CODE)"
[[ "$TAG" =~ ^v(.+)-f([0-9]{1,2})$ ]] || die "usage: $0 v<APP_VERSION_NAME>-f<N>, N from 0 to 99"
[[ "${BASH_REMATCH[1]}" == "$VERSION_NAME" ]] \
    || die "tag version ${BASH_REMATCH[1]} does not match APP_VERSION_NAME $VERSION_NAME"
PATCH=$((10#${BASH_REMATCH[2]}))
EXPECTED_CODE=$(( (VERSION_CODE * 100 + PATCH) * 10 + 9 ))   # 9 = afat ABI code
EXPECTED_NAME="$VERSION_NAME-f$PATCH"
[[ "$TAG" == "v$EXPECTED_NAME" ]] || die "write the tag as v$EXPECTED_NAME"

# --- Preconditions ---------------------------------------------------------------------
# Untracked files count too (ignored ones do not): they could end up in the build.
status="$(git status --porcelain --untracked-files=normal)" || die "git status failed"
dirty="$(grep -vxF " M $BUILD_VARS" <<<"$status" || true)"
[[ -z "$dirty" ]] || die "working tree is not clean (only an unstaged change to $BUILD_VARS is allowed):
$dirty"
git rev-parse -q --verify "refs/tags/$TAG" >/dev/null && die "tag $TAG already exists locally"
git ls-remote --exit-code --tags "$REMOTE" "refs/tags/$TAG" >/dev/null 2>&1 \
    && die "tag $TAG already exists on $REMOTE"
gh release view "$TAG" -R "$GH_REPO" >/dev/null 2>&1 && die "release $TAG already exists"
# A tag push must not start an Actions run (no quota): every workflow has to be off.
workflows="$(gh workflow list -R "$GH_REPO" --all)" || die "could not list workflows on $GH_REPO"
active="$(awk -F'\t' '$2 == "active"' <<<"$workflows")"
[[ -z "$active" ]] || die "workflows are active on $GH_REPO; disable them first (gh workflow disable):
$active"

# --- Signing and api credentials (never echoed) ----------------------------------------
KS_PROPS="$CONFIG_DIR/keystore.properties"
[[ -f "$KS_PROPS" ]] || die "missing $KS_PROPS"
TT_KEYSTORE_FILE="$(prop "$KS_PROPS" storeFile)"
TT_KEYSTORE_PASSWORD="$(prop "$KS_PROPS" storePassword)"
TT_KEY_ALIAS="$(prop "$KS_PROPS" keyAlias)"
TT_KEY_PASSWORD="$(prop "$KS_PROPS" keyPassword)"
for v in TT_KEYSTORE_FILE TT_KEYSTORE_PASSWORD TT_KEY_ALIAS TT_KEY_PASSWORD; do
    [[ -n "${!v}" ]] || die "$KS_PROPS lacks a value for $v"
done
export TT_KEYSTORE_FILE TT_KEYSTORE_PASSWORD TT_KEY_ALIAS TT_KEY_PASSWORD

API_PROPS="$CONFIG_DIR/api.properties"
if [[ -f "$API_PROPS" ]]; then
    TT_API_ID="$(prop "$API_PROPS" apiId)"
    TT_API_HASH="$(prop "$API_PROPS" apiHash)"
    [[ -n "$TT_API_ID" && -n "$TT_API_HASH" ]] || die "$API_PROPS lacks a value for apiId or apiHash"
    export TT_API_ID TT_API_HASH
    echo "api_id: from $API_PROPS"
else
    unset TT_API_ID TT_API_HASH
    grep -Eq '^[[:space:]]*public static int APP_ID = 4;' "$BUILD_VARS" \
        && die "no $API_PROPS and $BUILD_VARS has the upstream APP_ID; the APK could not log in"
    echo "api_id: from local $BUILD_VARS"
fi

export TT_FORK_PATCH="$PATCH"
export TT_ABI_FILTERS="${TT_ABI_FILTERS:-arm64-v8a}"

# Expected signing certificate, from the keystore.
KEYTOOL="$JAVA_HOME/bin/keytool"
[[ -x "$KEYTOOL" ]] || die "no keytool at $KEYTOOL; set JAVA_HOME_OVERRIDE"
EXPECTED_CERT="$("$KEYTOOL" -exportcert -keystore "$TT_KEYSTORE_FILE" \
    -alias "$TT_KEY_ALIAS" -storepass:env TT_KEYSTORE_PASSWORD 2>/dev/null \
    | openssl dgst -sha256 -r | cut -d' ' -f1)" || EXPECTED_CERT=""
[[ "$EXPECTED_CERT" =~ ^[0-9a-f]{64}$ ]] \
    || die "keytool could not read the certificate of alias $TT_KEY_ALIAS from $TT_KEYSTORE_FILE"

# Android SDK tools for the checks, found before the long build.
SDK_DIR="${ANDROID_HOME:-}"
[[ -n "$SDK_DIR" || ! -f local.properties ]] || SDK_DIR="$(prop local.properties sdk.dir)"
BUILD_TOOLS="$(ls -d "$SDK_DIR"/build-tools/* 2>/dev/null | sort -V | tail -n 1)" || BUILD_TOOLS=""
[[ -n "$SDK_DIR" && -x "$BUILD_TOOLS/apksigner" && -x "$BUILD_TOOLS/aapt" ]] \
    || die "no Android SDK build-tools with apksigner and aapt; set ANDROID_HOME or sdk.dir in local.properties"

# --- Build -----------------------------------------------------------------------------
TMP_ROOT="${TMPDIR:-/tmp}"
OUT_DIR="$(mktemp -d "${TMP_ROOT%/}/telegram-translate-$TAG.XXXXXX")"
LOG="$OUT_DIR/build.log"
echo "building $TAG (versionCode $EXPECTED_CODE, ABIs $TT_ABI_FILTERS), log: $LOG"
set +e
./gradlew --no-daemon :TMessagesProj_App:assembleAfatFork >"$LOG" 2>&1
status=$?
set -e
unset TT_KEYSTORE_PASSWORD TT_KEY_PASSWORD TT_API_ID TT_API_HASH
echo "build exit=$status"
tail -n 20 "$LOG"
[[ $status -eq 0 ]] || die "build failed, see $LOG"

APK="TMessagesProj_App/build/outputs/apk/afat/fork/app.apk"
[[ -f "$APK" ]] || die "no APK at $APK"

# --- Checks ----------------------------------------------------------------------------
certs="$("$BUILD_TOOLS/apksigner" verify --print-certs "$APK")"
# build-tools 36 prints "Signer #1 certificate ...", 37 prints "V2 Signer: certificate ...".
actual_cert="$(sed -n 's/^.*Signer.* certificate SHA-256 digest: //p' <<<"$certs" | sort -u)"
[[ "$(grep -c . <<<"$actual_cert")" -eq 1 ]] || die "APK must have exactly one signer"
[[ "$actual_cert" == "$EXPECTED_CERT" ]] \
    || die "APK signed with $actual_cert, expected $EXPECTED_CERT"

badging="$("$BUILD_TOOLS/aapt" dump badging "$APK")"
pkg_line="$(grep '^package:' <<<"$badging")"
[[ "$pkg_line" == *"name='org.telegram.messenger.beta'"* ]] || die "wrong package: $pkg_line"
[[ "$pkg_line" == *"versionCode='$EXPECTED_CODE'"* ]] || die "wrong versionCode: $pkg_line"
[[ "$pkg_line" == *"versionName='$EXPECTED_NAME'"* ]] || die "wrong versionName: $pkg_line"
grep -q 'application-debuggable' <<<"$badging" && die "APK is debuggable"
echo "checks ok: $pkg_line"
echo "signer SHA-256: $actual_cert"

ASSET="$OUT_DIR/telegram-translate-$EXPECTED_NAME.apk"
cp "$APK" "$ASSET"
APK_SHA="$(shasum -a 256 "$ASSET" | cut -d' ' -f1)"

if [[ -n "${TT_DRY_RUN:-}" ]]; then
    echo "TT_DRY_RUN set: built and checked $ASSET (sha256 $APK_SHA), not tagged or published"
    exit 0
fi

# --- Publish ---------------------------------------------------------------------------
# On a failure from here on, print how to finish or undo the release (see docs/UPDATES.md).
publish_failed() {
    {
        echo "error: release $TAG is incomplete. Either finish it:"
        [[ "$pushed" == 1 ]] || echo "  git push $REMOTE refs/tags/$TAG"
        echo "  gh release create $TAG $ASSET -R $GH_REPO --verify-tag --title $TAG"
        echo "  (if the release exists without the APK: gh release upload $TAG $ASSET -R $GH_REPO)"
        echo "or undo it:"
        echo "  gh release delete $TAG -R $GH_REPO --yes   # if a release was created"
        echo "  git tag -d $TAG"
        echo "  git push $REMOTE :refs/tags/$TAG   # if the tag reached $REMOTE"
    } >&2
}
pushed=0
git tag -a "$TAG" -m "$TAG"
trap publish_failed ERR
trap 'publish_failed; exit 130' INT TERM
git push "$REMOTE" "refs/tags/$TAG"
pushed=1
gh release create "$TAG" "$ASSET" -R "$GH_REPO" --verify-tag --title "$TAG" --notes "$(cat <<EOF
Fork release $EXPECTED_NAME (versionCode $EXPECTED_CODE), built locally from $(git rev-parse --short "$TAG^{commit}").

- APK SHA-256: \`$APK_SHA\`
- Signing certificate SHA-256: \`$actual_cert\`
EOF
)"
trap - ERR INT TERM
echo "released $TAG: $ASSET (sha256 $APK_SHA)"
