# Repository Guidelines

## Start Here

Check `git status --short --branch` and `git log -1`.
Use the feature map to find code and the release records to check what shipped.
[Feature map](README.md) · [Maintenance](开发文档.md#接手项目) ·
[Changes](CHANGELOG.md) · [Verification](测试报告.md)

## Project Structure

`app/src/main/java/app/marxistlibrary/reader/` contains Kotlin and Compose
feature packages. Reader scripts, PDF.js, and catalog data are in
`app/src/main/assets/`, with Android resources in `app/src/main/res/`.
Tests live in `app/src/test/` and `app/src/androidTest/`. Room schemas are in
`app/schemas/` and artwork in `design/`.

## Build, Test, and Run

Use JDK 17+, Android SDK Platform 37, and Build Tools 37.0.0. Set `sdk.dir`
in `local.properties`. Run the wrapper from the root with `.\gradlew.bat`
in Windows PowerShell.

- `./gradlew :app:assembleDebug` builds the debug APK.
- `adb install -r app/build/outputs/apk/debug/app-debug.apk` installs it on a connected device or emulator.
- `./gradlew :app:testDebugUnitTest :app:lintDebug` runs JVM tests and Android Lint.
- Build `:app:assembleDebugAndroidTest` alongside Debug, then use
  `python tools/device-regression.py --serial <device-serial>` on a test device.

## Coding Style

Use four spaces in Kotlin and match nearby JavaScript and CSS. Use
`PascalCase` for types and composables and `lowerCamelCase` for other
functions and properties. Reuse the owning feature's entry points. Explain
unusual archive markup in comments. Pin dependencies in `gradle/libs.versions.toml`.

## Testing Guidelines

Use JUnit 4 and behavior names in `*Test.kt`. Add focused regressions for
changed behavior. On a test device, check reader navigation and resume using
footnoted HTML and text or scanned PDFs as applicable. Check interrupted
downloads and offline opening. Verify Room migrations and update schema
exports. Preserve plain JSON backup compatibility. Clear temporary test
files and emulators created for the run after recording results.

## Commits and Pull Requests

Use imperative subjects such as `Prepare Marxist Library Android 1.1.12`.
In PRs, describe the change and checks, link issues, and show visible changes.

## Local Configuration and Releases

Keep local SDK settings, signing keys, and build artifacts outside Git.
Update `versionName`, `versionCode`, and `CHANGELOG.md` for releases. On the
original Windows account, build the exact source commit and run
`.tooling/sign-release.ps1 -Commit <full-commit>` with the existing key.
Compare the signer with the previous official APK and archive the APK and R8
mapping. Tag that commit `v<versionName>` and attach the APK to GitHub Releases.
See the [release runbook](开发文档.md#构建与发布) for commands and key recovery.
