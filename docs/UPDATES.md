# Phone updates through GitHub Releases and Obtainium

GitHub Actions brings in new Telegram versions, builds, tests and signs them, and publishes a
GitHub Release (`.github/workflows/sync-upstream.yml` and `release.yml`). Obtainium on the phone
sees the release and offers the update. No Mac is involved.

`scripts/release-local.sh` does a release from the Mac instead, for when Actions is not
available. It refuses to run while a workflow is active, so the two never publish the same tag.

The `fork` build type gives package `org.telegram.messenger.beta` (installs beside the Play
Store app, label "Unofficial Telegram Translate"), uses the release library code, is not debuggable, and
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

With Actions on, merging a pull request into the default branch is enough:
`release-on-merge.yml` tags the merge with the next `v<version>-f<N>`, runs the tests, builds and
publishes. Merges that only change docs, scripts or workflows release nothing. If the tests or
the build fail, nothing is published, the tag is removed and the run shows as failed in the
Actions tab; "Re-run all jobs" there tries again.

To release a commit by hand, push a tag on it: `git tag -a v13.4.6-f3 -m v13.4.6-f3`, then
`git push private v13.4.6-f3`.

From the Mac, with the workflows disabled:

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

## Getting new Telegram versions

`sync-upstream.yml` runs every day, and from the Actions tab with "Run workflow". It compares
the default branch with the official source, `DrKLO/Telegram`:

- Nothing new: it stops.
- Clean merge: it tags the merge `v<version>-f<N>`, runs the unit tests, builds and signs the
  APK, publishes the release and moves the default branch to it.
- Conflict, or failed tests or build: it releases nothing and opens an issue, which GitHub
  mails to you. It does not try that version again while the issue is open. To merge by hand:
  branch off the default branch, `git merge` upstream master, resolve, open a pull request,
  merge it (that publishes the release) and close the issue.

The official source is published some time after a Play Store release, so the fork is always a
little behind. In a public repo GitHub turns scheduled workflows off after 60 days without
activity; turn it on again in the Actions tab.

### Actions setup

Secrets: `TT_KEYSTORE_BASE64`, `TT_KEYSTORE_PASSWORD`, `TT_KEY_PASSWORD`, `TT_API_ID`,
`TT_API_HASH`. Variables: `TT_KEY_ALIAS`, `TT_CERT_SHA256` and optionally `TT_ABI_FILTERS`.
Set them with `gh secret set` and `gh variable set`, reading values from the files below so they
do not end up in the shell history. GitHub never shows secret values again, and does not give
them to workflows started by pull requests from forks.

Standard runners are free without limit for public repos. Private repos get a monthly allowance
shared by all private repos of the account, and stop building when it is used up.

To keep merges clean, put fork code in its own files and keep edits to upstream files small.
Fork strings go in `res/values/strings_fork.xml` and are read with `context.getString(...)`:
`LocaleController.getString(...)` only knows the strings in `strings.xml`.

## Phone setup (Obtainium)

1. Install Obtainium (from its GitHub releases page or F-Droid / IzzyOnDroid). Allow it to
   install apps: Android Settings > Apps > Obtainium > Install unknown apps > Allow.
2. The repo is public, so no GitHub token is needed. A token set earlier in Obtainium keeps
   working until it expires; then remove it.
3. Add app: URL `https://github.com/WalkingDucks/telegram-translate`. Leave "Include
   prereleases" off. Optional APK filter regex: `telegram-translate-.*\.apk`.
4. Settings: turn on background update checks and allow Obtainium notifications.
5. After the first tag, check that Obtainium shows the app with that version (for example
   `13.1.1-f1`). If not, open the app entry and refresh; a filter problem shows an
   error there.

## One-time switch from the debug build

The build on the phone today is signed with a different key, so Android will not update it
in place. Do this once:

1. Uninstall the old build (`org.telegram.messenger.beta`). Local data of that app goes
   (secret chats, local settings such as translation choices); cloud chats come back.
2. Install the release from Obtainium.
3. Log in again (the code arrives in the Play Store Telegram app).
4. Check Settings > Notifications that the Keep-Alive Service and Background connection
   are on, and allow the app unrestricted battery use, so messages keep arriving.

After this, every new tag installs over the current version without logging in again.
