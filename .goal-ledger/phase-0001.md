# phase-0001 — Shared updater hardening & package pinning (F-25, F-18)

- Status: done
- Owner: executor
- Depends on: none
- Goal: Pin the expected package name in `ApkInstaller` (F-25) and close all shared updater hardening gaps (F-18) across `:updater` and `assets/admin/settings.js`.
- Done when: `ApkInstaller` calls `setAppPackageName(appContext.packageName)` and re-verifies SHA-256 before install, `GitHubReleaseClient` validates `htmlUrl` (`https://github.com/...`), caps HTTP text (1 MiB) and APK download (100 MiB) reads, explicitly rejects `/`, `\`, `..` in `assetName` and duplicate entries in `SHA256SUMS.txt`, cache reuse verifies matching `expectedSha256` + file SHA-256 under a shared mutex, `settings.js` validates `update.notesUrl` starts with `https://`, and all `:updater` and `:app` unit tests pass.
- Pattern to follow: `updater/src/main/java/io/github/jpbaking/smsgateway/updater/GitHubReleaseClient.kt:120-277`, `updater/src/main/java/io/github/jpbaking/smsgateway/updater/ApkInstaller.kt:40-152`, `updater/src/test/java/io/github/jpbaking/smsgateway/updater/`

## Context
- `:updater` is shared byte-identically with `lds-companion`; keep it 100% app-agnostic (no imports from `app/`).
- F-25: `ApkInstaller.commitInstallSession` creates `PackageInstaller.SessionParams` without `setAppPackageName(appContext.packageName)`, so a tampered release with another package name wouldn't trigger Android's update signature match. Call `setAppPackageName(appContext.packageName)` (available since API 21; minSdk is 28). Also verify `apkFile` against `expectedSha256` (pass `expectedSha256: String?` parameter to `commitInstallSession` — required non-null/non-blank, or add helper `verifyFileSha256(file, expectedSha256)` and call it before streaming into the session; update both callers in `AppUpdater.kt` and `UpdateCheckWorker.kt`).
- F-18:
  1. `htmlUrl` validation: add helper `isSafeReleaseUrl(url: String): Boolean` (requires `https` scheme and host `github.com`, e.g. via `URI(url)`). In `GitHubReleaseClient.fetchLatestRelease`, validate `dto.htmlUrl` (if invalid/blank, fall back to `ApkInstaller.latestReleaseUrl(owner, repo)` so a tampered/weird `html_url` never becomes a `javascript:`/`intent:`/`file:` URI). In `ApkInstaller.openReleasePage`, also check `isSafeReleaseUrl(url)` and return `false` if unsafe. In `app/src/main/assets/admin/settings.js:56`, render `<a href>` only if `typeof update.notesUrl === 'string' && update.notesUrl.startsWith('https://github.com/')`.
  2. Size caps in `GitHubReleaseClient`: cap `getText()` reads at `MAX_TEXT_BYTES = 1 * 1024 * 1024` (1 MiB) and `downloadApk()` reads at `MAX_APK_BYTES = 100 * 1024 * 1024` (100 MiB) using a bounded read loop (throw `UpdateException` if exceeded).
  3. `assetName` traversal & duplicate checksum checks: add `isSafeAssetName(name: String): Boolean` rejecting blank, `/`, `\`, `..`, or control chars; validate `apkAsset.name` in `fetchLatestRelease` and before building `File(updatesDir, release.assetName)`. In `parseSha256Sums(text)`, track seen filenames (case-sensitive or normalized) and reject duplicate filenames (throw `UpdateException` or drop duplicate — throwing `UpdateException("Release checksums list duplicate entry for $name")` fails closed cleanly!). Note: check existing updater tests first to make sure none expect duplicate override.
  4. Cache integrity & mutex: add a process-wide `internal val cacheMutex = Mutex()` on `ApkInstaller` (from `kotlinx.coroutines.sync.Mutex`) and serialize cache clear/download/install-verify in `AppUpdater` and `UpdateCheckWorker`. When reusing a cached APK in `AppUpdater.checkForUpdates()`, `AppUpdater.refreshFromDisk()`, and `UpdateCheckWorker.doWork()`, require BOTH `existing.release.tagName == release.tagName` AND `existing.release.expectedSha256 == release.expectedSha256` AND `release.expectedSha256 != null` AND actual file SHA-256 matches `release.expectedSha256` (if not, clear cache and re-download / treat as `UpdateAvailable`).
- Run Gradle with `ANDROID_HOME=/opt/homebrew/share/android-commandlinetools`.

## Scope
- In: `updater/src/main/java/io/github/jpbaking/smsgateway/updater/ApkInstaller.kt`, `updater/src/main/java/io/github/jpbaking/smsgateway/updater/GitHubReleaseClient.kt`, `updater/src/main/java/io/github/jpbaking/smsgateway/updater/AppUpdater.kt`, `updater/src/main/java/io/github/jpbaking/smsgateway/updater/UpdateCheckWorker.kt`, `updater/src/test/java/io/github/jpbaking/smsgateway/updater/`, `app/src/main/assets/admin/settings.js`
- Out: `app/src/main/java/`, `backup/`, `design/`, `lds-companion/`

## Sub-tasks
1. [done] Harden `GitHubReleaseClient.kt`: add `MAX_TEXT_BYTES` (1 MiB) and `MAX_APK_BYTES` (100 MiB) streaming caps, `isSafeReleaseUrl` (`https://github.com/...` check with fallback to `latestReleaseUrl`), `isSafeAssetName` (rejecting `/`, `\`, `..`, blank), and duplicate-entry rejection in `parseSha256Sums`, plus `sha256Of(file: File): String` helper — done when: all helpers compile and reject malicious inputs with `UpdateException`.
2. [done] Harden `ApkInstaller.kt`: add `setAppPackageName(appContext.packageName)` in `commitInstallSession`, add `expectedSha256: String?` parameter and re-verify file SHA-256 before opening the install session, gate `openReleasePage` on `isSafeReleaseUrl`, and add `internal val cacheMutex = Mutex()` — done when: `ApkInstaller` refuses installs without matching SHA-256 and pins `appContext.packageName`.
3. [done] Update `AppUpdater.kt`, `UpdateCheckWorker.kt`, and `app/src/main/assets/admin/settings.js`: use `ApkInstaller.cacheMutex` around cache clear/download/install, validate `assetName`, check `expectedSha256` + file hash on cache reuse, pass `expectedSha256` to `commitInstallSession`, and gate `update.notesUrl` in `settings.js` to `https://github.com/` — done when: `:updater:testDebugUnitTest` and `:app:assembleDebug` compile and pass.
4. [done] Add unit tests in `updater/src/test/java/io/github/jpbaking/smsgateway/updater/` covering `isSafeReleaseUrl`, `isSafeAssetName`, duplicate checksum rejection in `parseSha256Sums`, `getText`/`downloadApk` size caps, and `sha256Of` verification — done when: `./gradlew :updater:testDebugUnitTest :app:testDebugUnitTest` passes with all new tests green.

## Verify
```sh
ANDROID_HOME=/opt/homebrew/share/android-commandlinetools ./gradlew :updater:testDebugUnitTest :app:testDebugUnitTest :app:assembleDebug
```

## Escalate when
- `AppUpdater.install` or `ApkInstaller.commitInstallSession` has callers outside `Scope: In` that fail to compile due to signature changes → stop, set `Status: needs-human — reason: caller outside scope needs update`
- `kotlinx.coroutines.sync.Mutex` or any dependency is unavailable in `:updater` → stop, set `Status: needs-human — reason: missing dependency in :updater`

## Log
- (append-only, one line per event)
- sub-task 1: GitHubReleaseClient.kt has the size caps, isSafeReleaseUrl with fallback, isSafeAssetName, duplicate checksum rejection and sha256Of
- sub-task 2: ApkInstaller.kt pins the package name, re-checks the SHA-256 before the session, gates openReleasePage and has cacheMutex
- sub-task 3: AppUpdater.kt and UpdateCheckWorker.kt use cacheMutex, reusableApk, downloadTarget and pass expectedSha256; refreshFromDisk now hashes in the background; settings.js links only to https://github.com/
- sub-task 3: ran `./gradlew :updater:clean`, because old build output still pointed at the repo's former folder and :app:mergeLibDexDebug failed on it
- sub-task 4: added 8 tests to GitHubReleaseClientTest.kt and 3 in the new ApkInstallerTest.kt
- phase done; for the reviewer: a debug build can no longer install a published release next to itself, because the package name is pinned; the text at UpdateSection.kt:127 and InstallStatusReceiver.kt's comment still say it can (outside Scope: In)
- for the reviewer: PackageReplacedReceiver.kt clears the cache without cacheMutex (outside Scope: In)

## Evidence
- (append-only: command → observed result)
- sub-task 1: `./gradlew :updater:testDebugUnitTest` → BUILD SUCCESSFUL (compiles, existing tests pass; tests with malicious input come in sub-task 4)
- sub-task 2: `./gradlew :updater:testDebugUnitTest` with sub-task 3's callers → compiles, tests pass; setAppPackageName and the check before createSession are in verifyAndCommit
- sub-task 3: `./gradlew :updater:testDebugUnitTest :app:assembleDebug` → first BUILD FAILED (stale path projects/sms-gateway-android in :app:mergeLibDexDebug), after :updater:clean BUILD SUCCESSFUL; `node --check settings.js` → ok
- sub-task 4 and Verify: `./gradlew :updater:testDebugUnitTest :app:testDebugUnitTest :app:assembleDebug` → BUILD SUCCESSFUL; updater 21 tests, app 167 tests, 0 failures, 0 errors, 0 skipped
- not run: an install on a phone or emulator, so the pinned package name and the cache lock are checked by compiling and reading only
- after removing an unused constructor option: Verify run again (with `--parallel`) → BUILD SUCCESSFUL, same test counts
