# Building, signing and installing

## GitHub Actions

| Workflow | Trigger | Output |
| --- | --- | --- |
| `android.yml` | push touching app/Gradle files, manual | debug APK + unsigned release APK artifacts |
| `ios.yml` | push touching `ios/`, manual | screenshots + ad-hoc IPA artifact |
| `ci.yml` | every push / PR to `main` | runs Android tests and iOS build on both platforms |
| `release.yml` | manual (`version`, `tag`) | signed APK artifact + ad-hoc IPA artifact, then one GitHub Release |

All action versions are pinned to commit SHAs.

### Release signing secrets

Set these under **Settings → Secrets and variables → Actions** before running `Release`:

- `KEYSTORE_BASE64` — `base64 -i release.jks`
- `KEYSTORE_PASSWORD`
- `KEY_ALIAS`
- `KEY_PASSWORD`

The APK is signed by the `release` signing config in `app/build.gradle.kts` (via the `KEYSTORE_*`
environment variables). Keep the keystore file safe: Android will not install an update signed with a
different key.

### About the IPA

The IPA is **ad-hoc signed**, not signed with an Apple Developer certificate. No Apple signing secrets are
configured, so it cannot be installed directly on a stock iPhone. Use AltStore, SideStore or Sideloadly to
re-sign it with your Apple ID and install it. Without these secrets, produce the IPA from the artifact and
re-sign on the device's signing tool.

## Local builds

Android (JDK 17, Android SDK platform 34 and build-tools 34.0.0 needed):

```bash
./gradlew assembleDebug testDebugUnitTest
# signed release, using the same env vars as CI:
KEYSTORE_PATH="$PWD/../release.jks" KEYSTORE_PASSWORD=... KEY_ALIAS=... KEY_PASSWORD=... ./gradlew assembleRelease
# KEYSTORE_PATH may be absolute, or relative to the app/ module directory.
```

iOS needs macOS with Xcode:

```bash
cd ios
xcodegen generate
xcodebuild -project Galaxios.xcodeproj -scheme Galaxios -configuration Release build CODE_SIGNING_ALLOWED=NO
```

## Installing on hardware

Watch (Galaxy Watch 4, ADB debugging/Wireless debugging enabled):

```bash
adb install -r ~/Downloads/Galaxios-debug.apk
```

iPhone (no Apple certificate available in CI): download the `Galaxios-ipa` artifact, then let AltStore or
Sideloadly re-sign and install it. The `galaxios-autodeploy` script can automate daily re-signing when
AltStore is running.
