# App signing

Android only installs an update over an existing app when both APKs are signed with the
same key and the new one has a higher `versionCode`. The **Build** workflow takes care of
both once a release key is stored as repository secrets:

- `versionCode` is the workflow run number, so every build is newer than the last.
- The release APK (artifact `podcastplayer-release-apk`) is signed with the stored key.
- The debug APK (artifact `podcastplayer-debug-apk`) uses the app id `app.podcastplayer.debug`,
  so it installs next to the release app instead of replacing it. It is signed with the same
  key when it is available.

Without the secrets (for example on pull requests from forks) everything still builds,
signed with a throwaway debug key, and no release APK is produced.

The key never goes into the repository. `.gitignore` already excludes `*.jks` and `*.keystore`.

## One-time setup

You need a JDK for `keytool` (Android Studio ships one, or install any JDK 17+).

1. **Create the key** (pick one strong password and use it for both prompts):

   ```sh
   keytool -genkeypair -v -keystore podcastplayer-release.jks -storetype PKCS12 \
     -alias podcastplayer -keyalg RSA -keysize 4096 -validity 36500 \
     -dname "CN=PodcastPlayer"
   ```

2. **Back it up.** Keep `podcastplayer-release.jks` and its password somewhere safe, such as
   a password manager. If the key is lost, the app has to be uninstalled (losing its data)
   before a build signed with a new key can be installed.

3. **Add four secrets** under the repository's *Settings → Secrets and variables → Actions →
   New repository secret*:

   | Secret | Value |
   | --- | --- |
   | `SIGNING_KEYSTORE_BASE64` | The keystore file encoded as base64 (see below) |
   | `SIGNING_STORE_PASSWORD` | The password from step 1 |
   | `SIGNING_KEY_PASSWORD` | The same password |
   | `SIGNING_KEY_ALIAS` | `podcastplayer` |

   To get the base64 text onto the clipboard:

   - Windows (PowerShell):
     `[Convert]::ToBase64String([IO.File]::ReadAllBytes("podcastplayer-release.jks")) | Set-Clipboard`
   - macOS: `base64 -i podcastplayer-release.jks | pbcopy`
   - Linux: `base64 -w0 podcastplayer-release.jks` and copy the output

   Or, with the GitHub CLI, from the folder holding the key:

   ```sh
   base64 -w0 podcastplayer-release.jks | gh secret set SIGNING_KEYSTORE_BASE64
   gh secret set SIGNING_STORE_PASSWORD
   gh secret set SIGNING_KEY_PASSWORD
   gh secret set SIGNING_KEY_ALIAS --body podcastplayer
   ```

4. Re-run the **Build** workflow (or push a commit) and download `podcastplayer-release-apk`.

The first time, uninstall any earlier build that was signed with a different key. After
that, each new release APK installs over the previous one and keeps the app's data.

## Local signed builds

Set the same values as environment variables before running Gradle:

```sh
export SIGNING_STORE_FILE=/path/to/podcastplayer-release.jks
export SIGNING_STORE_PASSWORD=...
export SIGNING_KEY_ALIAS=podcastplayer
export SIGNING_KEY_PASSWORD=...
export BUILD_NUMBER=1000   # must be higher than the installed build's versionCode
./gradlew :androidApp:assembleRelease
```
