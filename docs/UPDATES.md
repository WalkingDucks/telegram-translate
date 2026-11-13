# Phone updates through GitHub Releases and Obtainium

Releases are built, signed and checked on the Mac with `scripts/release-local.sh`, which then
pushes the tag and attaches `telegram-translate-13.1.1-f1.apk` to a GitHub Release. Obtainium
on the phone sees the release and offers the update. Publishing a release uses no GitHub
Actions minutes.

The CI workflow `.github/workflows/release.yml` is disabled (`gh workflow disable`) because
the account has no Actions quota. The script refuses to push a tag while a release workflow
is active.

The `fork` build type gives package `org.telegram.messenger.beta` (installs beside the Play
Store app, label "Telegram Beta"), uses the release library code, is not debuggable, and
skips R8 so fork code is not stripped.

## One-time setup (on the Mac)

Files in `~/.config/telegram-translate/` (directory mode 700, files mode 600, never commit
them):

| File | Keys | Purpose |
| --- | --- | --- |
| `release.jks` | | PKCS12 release key, alias `telegram-translate`, RSA 4096 |
| `keystore.properties` | `storeFile`, `storePassword`, `keyAlias`, `keyPassword` | signing |
| `api.properties` (optional) | `apiId`, `apiHash` | api_id/api_hash from my.telegram.org |

Without `api.properties` the build uses the values in a local, uncommitted edit of
`BuildVars.java`; the script stops if that file still has the upstream `APP_ID = 4`.

The key was created with:

```sh
keytool -genkeypair -keystore ~/.config/telegram-translate/release.jks \
  -storetype PKCS12 -alias telegram-translate \
  -keyalg RSA -keysize 4096 -validity 36500 -dname "CN=telegram-translate"
```

PKCS12 uses the same password for the store and the key. Back up `release.jks` and
`keystore.properties` offline (for example an encrypted USB stick). Every update must be
signed with this key. If it is lost, Android refuses updates: you must uninstall, install a
build with a new key and log in again.

Certificate SHA-256 (public): run
`keytool -list -v -keystore ~/.config/telegram-translate/release.jks -alias telegram-translate`
and read the `SHA256:` line. Each release's notes also list it.

## Cutting a release

From a clean checkout of the commit to release (only `BuildVars.java` may have an unstaged
change; untracked files that `.gitignore` does not cover also stop the script):

```sh
scripts/release-local.sh v13.1.1-f1
TT_DRY_RUN=1 scripts/release-local.sh v13.1.1-f1   # build and check only
```

The script checks the tag, builds `:TMessagesProj_App:assembleAfatFork` (log in `$TMPDIR`),
checks with `apksigner` that the APK is signed with the keystore certificate and with `aapt`
the package, version code, version name and that it is not debuggable, then creates an
annotated tag, pushes only that tag to `private` and runs `gh release create` with the APK
and its SHA-256 in the notes. `TT_ABI_FILTERS` defaults to `arm64-v8a` (check the phone with
`adb shell getprop ro.product.cpu.abi`). `JAVA_HOME_OVERRIDE` replaces the default JBR 21 path.
`TT_CONFIG_DIR` replaces `~/.config/telegram-translate`, `TT_REMOTE` the git remote (`private`)
and `TT_GH_REPO` the GitHub repo (`WalkingDucks/telegram-translate`). The script refuses to run
while any GitHub Actions workflow on the repo is active, or when `gh` cannot list them.

Tag format: `v<APP_VERSION_NAME>-f<N>`. `APP_VERSION_NAME` is the upstream version in
`gradle.properties` (the script checks they match). `N` is the fork release number for that
upstream version, 0 to 99: use `f1`, `f2`, ... and start again at `f1` after merging a new
upstream version. A new release is marked "latest".

### Recovering from a failed release

If the tag push or `gh release create` fails, the script prints the exact commands for its
state. Either finish the release (push the tag if it was not pushed, then
`gh release create <tag> <apk> -R WalkingDucks/telegram-translate --verify-tag --title <tag>`
with the APK path it printed; if the release exists but has no APK, use
`gh release upload <tag> <apk> -R WalkingDucks/telegram-translate` instead), or undo it with
`gh release delete <tag> -R WalkingDucks/telegram-translate --yes` (if a release was created),
`git tag -d <tag>` and `git push private :refs/tags/<tag>`, then run the script again.

### Version code

```
versionCode = (APP_VERSION_CODE * 100 + N) * 10 + 9
```

`APP_VERSION_CODE` comes from upstream `gradle.properties`, `N` from the tag, and `9` is the
upstream ABI code of the `afat` flavor. Example: upstream 7237, tag `v13.1.1-f1` gives
`7237019`; `f2` gives `7237029`; upstream 7238 with `f1` gives `7238019`. So the code rises with
every fork release and with every upstream update. The version name is `13.1.1-f1`.

## Local builds

`./gradlew :TMessagesProj_App:assembleAfatFork` builds the release variant without publishing. These environment
variables (or Gradle properties, for example in `~/.gradle/gradle.properties`) are read:

| Name | Purpose | When unset |
| --- | --- | --- |
| `TT_KEYSTORE_FILE`, `TT_KEYSTORE_PASSWORD`, `TT_KEY_ALIAS`, `TT_KEY_PASSWORD` | release signing | signed with the repo test key (`TMessagesProj/config/release.keystore`); setting only some of them fails the build |
| `TT_API_ID`, `TT_API_HASH` | api_id and api_hash, override `BuildVars` | values in `BuildVars.java` are used; set both or neither |
| `TT_FORK_PATCH` | `N` in the version code | 0 |
| `TT_ABI_FILTERS` | comma-separated ABIs from `armeabi-v7a`, `arm64-v8a`, `x86`, `x86_64` | all four ABIs (the release script defaults to `arm64-v8a`) |

`assembleAfatDebug` is unchanged.

## Phone setup (Obtainium)

1. Install Obtainium (from its GitHub releases page or F-Droid / IzzyOnDroid). Allow it to
   install apps: Android Settings > Apps > Obtainium > Install unknown apps > Allow.
2. Create a fine-grained token on GitHub: Settings > Developer settings > Personal access
   tokens > Fine-grained tokens > Generate new token. Resource owner `WalkingDucks`,
   Repository access "Only select repositories" > `telegram-translate`, Repository
   permissions > Contents: Read-only (Metadata read-only is added automatically). Pick an
   expiry and renew the token before it runs out.
3. In Obtainium, Settings > GitHub: paste the token as the personal access token.
4. Add app: URL `https://github.com/WalkingDucks/telegram-translate`. Leave "Include
   prereleases" off. Optional APK filter regex: `telegram-translate-.*\.apk`.
5. Settings: turn on background update checks and allow Obtainium notifications.
6. After the first tag, check that Obtainium shows the app with that version (for example
   `13.1.1-f1`). If not, open the app entry and refresh; a token or filter problem shows an
   error there.

## One-time switch from the debug build

The build on the phone today is signed with a different key, so Android will not update it
in place. Do this once:

1. Uninstall "Telegram Beta" (`org.telegram.messenger.beta`). Local data of that app goes
   (secret chats, local settings such as translation choices); cloud chats come back.
2. Install the release from Obtainium.
3. Log in again (the code arrives in the Play Store Telegram app).
4. Check Settings > Notifications that the Keep-Alive Service and Background connection
   are on, and allow "Telegram Beta" unrestricted battery use, so messages keep arriving.

After this, every new tag installs over the current version without logging in again.
