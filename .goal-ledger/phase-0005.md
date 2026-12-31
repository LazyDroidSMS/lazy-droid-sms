# phase-0005 — Backup archive hardening, restore validation & warnings (F-02)

- Status: done
- Owner: executor
- Depends on: none
- Goal: Harden shared `BackupArchive` against zip bombs / malformed manifests, use UTC timestamps in `BackupStore`, validate restored webhooks and settings in `GatewayBackupCodec`, and strengthen unencrypted/restore warnings (F-02).
- Done when: `BackupArchive.readZip` enforces entry-count and byte caps and rejects duplicates, `formatVersion <= 0`, and `encrypted == true`; `BackupStore` formats filenames in UTC; `UNENCRYPTED_WARNING` calls out cloud-synced folders; `GatewayBackupCodec` validates restored webhooks and settings ranges; `BackupSection` restore confirmation includes a secret-rotation reminder; and all `:backup` and `:app` tests pass.
- Pattern to follow: `backup/src/main/java/io/github/jpbaking/smsgateway/backup/BackupArchive.kt:71-123`, `backup/src/test/java/io/github/jpbaking/smsgateway/backup/BackupArchiveTest.kt:1-86`, `app/src/main/java/io/github/jpbaking/smsgateway/data/GatewayBackupCodec.kt:349-358`, `app/src/test/java/io/github/jpbaking/smsgateway/GatewayBackupCodecTest.kt:80-95`

## Context
- F-02 (decision locked by owner: no encryption UI; harden archive, restore validation, cloud-folder warning, and restore rotation checklist):
  1. Shared `backup/` module (`BackupArchive.kt`):
     - Enforce `MAX_ENTRIES = 16`, `MAX_MANIFEST_BYTES = 64 * 1024`, and `MAX_DATA_BYTES = 64 * 1024 * 1024` using a bounded streaming reader helper (`readEntryBytes`) instead of unbounded `zip.readBytes()`.
     - Reject duplicate `manifest.json` or `data.json` entries (throw `BackupException`).
     - Reject `manifest.formatVersion <= 0` (throw `BackupException`).
     - Reject `manifest.encrypted` (`if (manifest.encrypted) throw BackupException("Encrypted backups are not supported by this version.")`).
     - Keep `backup/` 100% app-agnostic (it is shared with `lds-companion`; never import gateway-specific types in `backup/`).
  2. Shared `backup/` module (`BackupStore.kt`):
     - Set `TimeZone.getTimeZone("UTC")` on `SimpleDateFormat` when generating backup filenames so DST/timezone changes cannot mis-order pruned backups.
  3. Shared `backup/` module (`BackupHost.kt`):
     - Update `BackupManager.UNENCRYPTED_WARNING` to specifically mention cloud-synced folders (such as Google Drive, Dropbox, or OneDrive).
  4. Gateway `GatewayBackupCodec.kt`:
     - Extend `validate(settings: GatewaySettingsSnapshot)` to validate retry & retention ranges matching `AdminApi` / `Settings`: `webhookRetryIntervalSeconds in 10..99_999`, `webhookRetryMaxHours in 0..Settings.MAX_RETRY_MAX_HOURS` (note: `0` is allowed for legacy backups because `Settings.retryMaxHours(0)` maps it to 72 h, while negative or > 720 is rejected), `messageRetentionDays in 0..99_999`.
     - Add `internal fun validateWebhooks(webhooks: List<WebhookSnapshot>)` and call it in `restore()` before stopping the server: for each webhook, construct `CreateWebhookRequest(url = w.url, events = w.events.split(',').map { it.trim() }.filter { it.isNotEmpty() }, headers = w.headers.map { HeaderInput(it.key, it.value, it.isSecret) })` and call `.problem()` (from `WebhookInput.kt`). If non-null, throw `BackupException("Backup contains an invalid webhook: $problem")`. (Also ensure `w.id.isNotBlank()`.)
  5. Gateway `BackupSection.kt`:
     - In the `pendingRestore` `ConfirmDialog`, add a concise reminder that restored backups bring back the backup's API keys and webhooks (including any later revoked/deleted), and if the backup file was stored in a shared or cloud-synced folder, rotate webhook secrets, the tunnel token, and the HTTPS certificate afterwards.
- Note: Run Gradle with `ANDROID_HOME=/opt/homebrew/share/android-commandlinetools`.

## Scope
- In: `backup/src/main/java/io/github/jpbaking/smsgateway/backup/BackupArchive.kt`, `backup/src/main/java/io/github/jpbaking/smsgateway/backup/BackupStore.kt`, `backup/src/main/java/io/github/jpbaking/smsgateway/backup/BackupHost.kt`, `backup/src/test/java/io/github/jpbaking/smsgateway/backup/BackupArchiveTest.kt`, `app/src/main/java/io/github/jpbaking/smsgateway/data/GatewayBackupCodec.kt`, `app/src/main/java/io/github/jpbaking/smsgateway/ui/BackupSection.kt`, `app/src/test/java/io/github/jpbaking/smsgateway/GatewayBackupCodecTest.kt`
- Out: `lds-companion/`, `updater/`, `design/`

## Sub-tasks
1. [done] Harden `BackupArchive.readZip` in `backup/src/main/java/io/github/jpbaking/smsgateway/backup/BackupArchive.kt` with bounded streaming reads (`MAX_ENTRIES = 16`, `MAX_MANIFEST_BYTES = 64 * 1024`, `MAX_DATA_BYTES = 64 * 1024 * 1024`), duplicate-entry rejection, `formatVersion <= 0` rejection, and `manifest.encrypted == true` rejection — done when: all checks throw `BackupException` with clear messages.
2. [done] Set UTC timezone on `SimpleDateFormat` in `backup/src/main/java/io/github/jpbaking/smsgateway/backup/BackupStore.kt`, and update `BackupManager.UNENCRYPTED_WARNING` in `backup/src/main/java/io/github/jpbaking/smsgateway/backup/BackupHost.kt` to mention cloud-synced folders — done when: both changes compile and `:backup:testDebugUnitTest` passes.
3. [done] Add unit tests in `backup/src/test/java/io/github/jpbaking/smsgateway/backup/BackupArchiveTest.kt` covering duplicate `manifest.json`/`data.json`, more than `MAX_ENTRIES` entries, oversized `manifest.json` (>64 KiB), `formatVersion = 0` and `-1`, and `encrypted = true` — done when: `:backup:testDebugUnitTest` passes with all new tests green.
4. [done] Extend `GatewayBackupCodec.validate(settings)` for retry/retention ranges and add `validateWebhooks(webhooks)` (called in `restore()`) reusing `WebhookInput`'s `CreateWebhookRequest.problem()` in `app/src/main/java/io/github/jpbaking/smsgateway/data/GatewayBackupCodec.kt`, and add the restore-time secret-rotation & restored-keys/webhooks reminder to `pendingRestore` in `app/src/main/java/io/github/jpbaking/smsgateway/ui/BackupSection.kt` — done when: invalid restored webhooks (bad URL scheme, CRLF header, reserved `X-Gateway-*` header, duplicate header, unknown event) and out-of-range retry/retention settings throw `BackupException`.
5. [done] Add unit tests in `app/src/test/java/io/github/jpbaking/smsgateway/GatewayBackupCodecTest.kt` for invalid restored webhooks and out-of-range retry/retention settings (and verify `webhookRetryMaxHours = 0` legacy backups remain accepted) — done when: `./gradlew assembleDebug testDebugUnitTest` passes across all modules.

## Verify
```sh
ANDROID_HOME=/opt/homebrew/share/android-commandlinetools ./gradlew :backup:testDebugUnitTest :app:testDebugUnitTest :app:assembleDebug
```

## Escalate when
- `CreateWebhookRequest` or `HeaderInput` visibility prevents calling `problem()` from `GatewayBackupCodec.kt` without changing `Dto.kt` → stop, set `Status: needs-human — reason: visibility of CreateWebhookRequest/HeaderInput in Dto.kt`
- Any existing backup snapshot test fails due to stricter validation → stop, set `Status: needs-human — reason: <exact test failure>`

## Log
- (append-only, one line per event)
- sub-task 1: readZip reads through a counting reader with the three limits, and refuses duplicates, formatVersion below 1 and encrypted. Entries with other names are skipped as before, but with the data limit too, because skipping also unpacks them
- sub-task 2: file name stamp moved to BackupStore.fileStamp (UTC) so that it can be tested; UNENCRYPTED_WARNING names Google Drive, Dropbox and OneDrive
- sub-task 3: 7 new tests in BackupArchiveTest, including two beyond the list: oversized data.json / unknown entry, and UTC file names
- sub-tasks 1 to 3 were edited and checked together, so they were not marked ongoing one by one
- sub-task 4: validate() checks the retry interval, retry limit and retention; validateWebhooks() runs in restore() before the server stops and before anything is replaced; the restore dialog has the reminder about keys, webhooks and rotation
- sub-task 5: 2 new tests in GatewayBackupCodecTest, with the edges of each range, webhookRetryMaxHours = 0 accepted, and every kind of bad webhook from sub-task 4
- sub-tasks 4 and 5 were edited and checked together, so sub-task 5 was not marked ongoing by itself

## Evidence
- (append-only: command → observed result)
- sub-tasks 1 to 3: ./gradlew :backup:testDebugUnitTest → BUILD SUCCESSFUL, 11 tests, 0 failed, 0 skipped
- sub-tasks 4 and 5: ./gradlew :app:testDebugUnitTest --tests '*GatewayBackupCodecTest' → BUILD SUCCESSFUL, 6 tests, 0 failed
- sub-task 4: that restore() calls validateWebhooks was checked by reading, not by a test; the restore dialog compiles but was not looked at on a device or emulator
- Verify: ANDROID_HOME=/opt/homebrew/share/android-commandlinetools ./gradlew :backup:testDebugUnitTest :app:testDebugUnitTest :app:assembleDebug → exit 0, BUILD SUCCESSFUL
- all modules: ANDROID_HOME=/opt/homebrew/share/android-commandlinetools ./gradlew assembleDebug testDebugUnitTest → exit 0, BUILD SUCCESSFUL; app 167, backup 11, updater 10, design 7 tests, 0 failed, 0 skipped
