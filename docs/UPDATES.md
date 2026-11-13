# Phone updates through GitHub Releases and Obtainium

Pushing a tag such as `v13.1.1-f1` runs `.github/workflows/release.yml`. It builds the
`afatFork` variant, signs it with the fork release key, checks it, and attaches
`telegram-translate-13.1.1-f1.apk` to a GitHub Release. Obtainium on the phone sees the
release and offers the update.

The `fork` build type gives package `org.telegram.messenger.beta` (installs beside the Play
Store app, label "Telegram Beta"), uses the release library code, is not debuggable, and
skips R8 so fork code is not stripped and the build fits a standard GitHub runner.

## One-time setup (on the Mac)

### 1. Create the release key

```sh
mkdir -p ~/.config/telegram-translate
chmod 700 ~/.config/telegram-translate
keytool -genkeypair -keystore ~/.config/telegram-translate/release.jks \
  -storetype PKCS12 -alias telegram-translate \
  -keyalg RSA -keysize 4096 -validity 36500 -dname "CN=telegram-translate"
chmod 600 ~/.config/telegram-translate/release.jks
```

`keytool` asks for a password (input is hidden). PKCS12 uses the same password for the store
and the key. Save the password in your password manager.

Back up `release.jks` and its password offline (for example an encrypted USB stick). Every
update must be signed with this key. If it is lost, Android refuses updates: you must
uninstall, install a build with a new key and log in again.

### 2. Add the GitHub secrets and variables

Secret values are read from a file or typed at a hidden prompt, so they are never echoed or
kept in shell history.

```sh
R=WalkingDucks/telegram-translate
base64 -i ~/.config/telegram-translate/release.jks | gh secret set TT_KEYSTORE_BASE64 -R "$R"
gh secret set TT_KEYSTORE_PASSWORD -R "$R"   # paste the keystore password
gh secret set TT_KEY_PASSWORD -R "$R"        # paste the same password again
gh secret set TT_API_ID -R "$R"              # api_id from my.telegram.org
gh secret set TT_API_HASH -R "$R"            # api_hash from my.telegram.org
gh secret list -R "$R"                       # shows the five names, never the values
```

The key alias and the certificate fingerprint are not secret, so they are repository
variables. The fingerprint lets the workflow check that every APK is signed with this key.
`keytool` asks for the keystore password at a hidden prompt:

```sh
gh variable set TT_KEY_ALIAS -R "$R" --body telegram-translate
keytool -list -v -keystore ~/.config/telegram-translate/release.jks -alias telegram-translate \
  | sed -n 's/^[[:space:]]*SHA256: //p'      # prints AB:CD:... (public, safe to show)
gh variable set TT_CERT_SHA256 -R "$R" --body "<the SHA256 value printed above>"
gh variable list -R "$R"
```

The workflow stops with a clear error naming any secret or `TT_KEY_ALIAS` that is missing. If
`TT_CERT_SHA256` is unset it only warns; if set, a different signing certificate fails the
build.

ABIs: CI builds only `arm64-v8a` by default (much faster, smaller APK), which runs on almost
all current phones (check with `adb shell getprop ro.product.cpu.abi`). To build all four
ABIs instead:

```sh
gh variable set TT_ABI_FILTERS -R "$R" --body armeabi-v7a,arm64-v8a,x86,x86_64
```

## Cutting a release

Tag the commit to release and push the tag:

```sh
git tag v13.1.1-f1
git push private v13.1.1-f1
```

Tag format: `v<APP_VERSION_NAME>-f<N>`. `APP_VERSION_NAME` is the upstream version in
`gradle.properties` (the workflow checks they match). `N` is the fork release number for that
upstream version, 0 to 99: use `f1`, `f2`, ... and start again at `f1` after merging a new
upstream version.

To rebuild an existing tag (replaces the APK and notes on its release):

```sh
gh workflow run release.yml -R WalkingDucks/telegram-translate -f tag=v13.1.1-f1
```

A tag push marks its release as "latest". A manual run never marks a new release as latest,
so rebuilding an old tag cannot make Obtainium offer an older version.

### Version code

```
versionCode = (APP_VERSION_CODE * 100 + N) * 10 + 9
```

`APP_VERSION_CODE` comes from upstream `gradle.properties`, `N` from the tag, and `9` is the
upstream ABI code of the `afat` flavor. Example: upstream 7237, tag `v13.1.1-f1` gives
`7237019`; `f2` gives `7237029`; upstream 7238 with `f1` gives `7238019`. So the code rises with
every fork release and with every upstream update. The version name is `13.1.1-f1`.

## Local builds

`./gradlew :TMessagesProj_App:assembleAfatFork` builds the same variant. These environment
variables (or Gradle properties, for example in `~/.gradle/gradle.properties`) are read:

| Name | Purpose | When unset |
| --- | --- | --- |
| `TT_KEYSTORE_FILE`, `TT_KEYSTORE_PASSWORD`, `TT_KEY_ALIAS`, `TT_KEY_PASSWORD` | release signing | signed with the repo test key (`TMessagesProj/config/release.keystore`); setting only some of them fails the build |
| `TT_API_ID`, `TT_API_HASH` | api_id and api_hash, override `BuildVars` | values in `BuildVars.java` are used; set both or neither |
| `TT_FORK_PATCH` | `N` in the version code | 0 |
| `TT_ABI_FILTERS` | comma-separated ABIs from `armeabi-v7a`, `arm64-v8a`, `x86`, `x86_64` | all four ABIs locally (CI default is `arm64-v8a`) |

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
