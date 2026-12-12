---
name: release-pokescale
description: >-
  End-to-end release checklist for PokeScale (Web/PWA + GitHub APK + Google Play AAB).
  Use whenever the user asks to prepare, build, upload, or publish a new PokeScale release,
  bump the app version, or update Play Console / GitHub Releases.
---

# Release PokeScale Runbook

Always follow every step in order when preparing or shipping a PokeScale release.

## 1. Bump Semantic App Version Everywhere
Increment the patch version (e.g., `1.3.6` -> `1.3.7`) unless the user requests a minor or major bump. Update **all** of these files (and run `git -c safe.directory=* grep "<old-version>" -- . ":!package-lock.json"` afterward to confirm none were missed):

1. `android/app/build.gradle.kts` (`versionName = "X.Y.Z"`)
2. `android/app/src/main/java/app/pokescale/scanner/MainActivity.kt` (fallback `"X.Y.Z"` version strings)
3. `package.json` (`"version": "X.Y.Z"`)
4. `.github/workflows/build-android-apk.yml` (versioned APK/AAB/mapping filenames, `RELEASE_TAG`, `--title`, `--notes`)
5. `CHANGELOG.md` (add a new `## [X.Y.Z] - YYYY-MM-DD` section at the top)
6. `GEMINI.md` (header `currently vX.Y.Z`)
7. `server.ts` (`ANDROID_BUILD_README` version string)
8. `src/components/AndroidApkPanel.tsx` & `src/utils/githubReleaseUpdater.ts` (current version string & UI badges)
9. `src/utils/showcase.test.ts` (static assertions checking `versionName = "X.Y.Z"`, `vX.Y.Z`, and `PokeScale-PlayStore-mapping-vX.Y.Z-b`)

## 2. Run Verification Gate
From the repository root (in Windows PowerShell 5.1, use `;` rather than `&&`):
```powershell
npm test; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }; npm run lint; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }; npm run build
```

## 3. Build & Inspect Release Artifacts
```powershell
Set-Location android; .\gradlew.bat assembleGithubRelease bundlePlayRelease --stacktrace
```
Verify:
- `android/app/build/outputs/bundle/playRelease/app-play-release.aab` contains `BUNDLE-METADATA/com.android.tools.build.obfuscation/proguard.map`, contains **0** `.so` files, and its merged manifest has the bumped `android:versionName` and a strictly higher `android:versionCode`.
- `android/app/build/outputs/apk/github/release/app-github-release.apk` retains bundled `libmlkit_google_ocr_pipeline.so`.

## 4. Always Commit & Push to GitHub
Every release MUST be committed and pushed to GitHub so GitHub Actions builds and publishes the matching GitHub Release APK and Play Store AAB artifacts:
```powershell
git -c safe.directory=* status
git -c safe.directory=* add -A
git -c safe.directory=* commit -m "release: vX.Y.Z — <short summary>"
git -c safe.directory=* push
```

## 5. Google Play Console Upload & Release Notes
- Open Google Play Console (`https://play.google.com/console`) on the target track.
- Enter concise `en-US` release notes (strictly <= 500 characters) matching `CHANGELOG.md`.
- Upload `android/app/build/outputs/bundle/playRelease/app-play-release.aab` (if browser sandbox blocks `setInputFiles` on `play.google.com`, leave the release form open with release notes filled in and provide the exact `.aab` path).
- Stop before clicking final **Start rollout / Send changes for review** unless explicitly instructed otherwise, and give the user the final confirmation steps.
