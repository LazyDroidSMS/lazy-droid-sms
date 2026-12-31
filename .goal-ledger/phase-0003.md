# phase-0003 — Regenerate-key webhook cleanup & backup restore key/webhook preview (F-23, F-26)

- Status: done
- Owner: executor
- Depends on: none
- Goal: Let the owner see and optionally delete a key's webhooks when regenerating it (F-23), and show the API keys and webhooks contained in a backup before restoring it (F-26).
- Done when: `ApiKeyScreen`'s regenerate dialog lists the key's existing webhooks (if any) with an opt-in checkbox to delete them on regenerate, `docs/security.md` recommends revoking (not regenerating) a leaked key, `BackupSection`'s restore confirmation previews the backup's API key names and webhook URLs, and unit tests + `:app:assembleDebug :app:lintDebug` pass.
- Pattern to follow: `app/src/main/java/io/github/jpbaking/smsgateway/ui/ApiKeysSection.kt:195-316`, `app/src/main/java/io/github/jpbaking/smsgateway/ui/BackupSection.kt:238-265`, `app/src/main/java/io/github/jpbaking/smsgateway/data/ApiKeys.kt:50-72`

## Context
- F-23: Regenerating an API key keeps its ID and therefore its webhooks — if a leaked key was used to register a rogue webhook, regenerating leaves that webhook delivering incoming SMS.
  - In `ApiKeys.kt`: add optional parameter `deleteWebhooks: Boolean = false` to `regenerate(id: String, deleteWebhooks: Boolean = false): Issued?` (default `false` preserves backwards compatibility for existing callers like `AdminApi` and tests). When `deleteWebhooks` is `true`, call `webhooks.deleteByKey(id)`.
  - In `ApiKeysSection.kt` (`ApiKeyScreen`): when `confirmRegenerate` opens, load the key's webhooks (`app.db.webhooks().byKey(key.id)`). If the key has webhooks, show their URLs (e.g., host/URL summary, up to 5 + `"and N more"`) inside the regenerate `AlertDialog` with a checkbox `"Also delete these N webhooks"` (default unchecked for routine rotation, easy 1-tap toggle for a leak) and pass `deleteWebhooks` to `app.apiKeys.regenerate(key.id, deleteWebhooks)`. Also note in the dialog: if the key leaked, revoke it or delete its webhooks.
  - In `docs/security.md`: clarify that a *leaked* key should be **revoked** (which deletes its webhooks), not just regenerated, because regenerating keeps existing webhooks unless deleted.
- F-26: Restoring an older backup brings back API keys revoked and webhooks deleted since that backup.
  - In `GatewayBackupCodec.kt`: add a pure `internal fun preview(archive: ParsedBackupArchive): RestorePreview` helper (with `data class RestorePreview(val apiKeyNames: List<String>, val webhookUrls: List<String>)`) decoding `archive.dataJson` safely (returning empty lists if unreadable, or throwing `BackupException` cleanly).
  - In `BackupSection.kt`: compute `val preview = remember(archive) { runCatching { GatewayBackupCodec.preview(archive) }.getOrNull() }` for `pendingRestore` and list the API key names and webhook hosts/URLs (up to 5 each + `"and N more"`) in the restore confirmation dialog right above the existing revoked-keys/rotation warning so the user sees exactly which keys and webhooks will come back before confirming.
- Run Gradle with `ANDROID_HOME=/opt/homebrew/share/android-commandlinetools`.

## Scope
- In: `app/src/main/java/io/github/jpbaking/smsgateway/data/ApiKeys.kt`, `app/src/main/java/io/github/jpbaking/smsgateway/ui/ApiKeysSection.kt`, `app/src/main/java/io/github/jpbaking/smsgateway/data/GatewayBackupCodec.kt`, `app/src/main/java/io/github/jpbaking/smsgateway/ui/BackupSection.kt`, `docs/security.md`, `docs/events.md`, `docs/admin.md`, `app/src/test/java/io/github/jpbaking/smsgateway/KeyAccessTest.kt`, `app/src/test/java/io/github/jpbaking/smsgateway/GatewayBackupCodecTest.kt`
- Out: `backup/`, `updater/`, `design/`, `app/src/main/assets/admin/`

## Sub-tasks
1. [done] Add `deleteWebhooks: Boolean = false` parameter to `ApiKeys.regenerate` in `ApiKeys.kt`, and add a unit test in `KeyAccessTest.kt` verifying `regenerate(id, deleteWebhooks = true)` deletes the key's webhooks while `deleteWebhooks = false` keeps them — done when: `:app:testDebugUnitTest --tests '*KeyAccessTest'` passes.
2. [done] Update `ApiKeyScreen`'s regenerate dialog in `ApiKeysSection.kt` to list the key's webhooks (when non-empty) and offer a checkbox to delete them on regenerate, update `docs/security.md` to advise revoking a leaked key, and update `docs/events.md` (note `Last-Event-ID` replay needs `read` scope) and `docs/admin.md:164` (note admin scope-expansion notification) — done when: code compiles cleanly and docs are consistent.
3. [done] Add `GatewayBackupCodec.RestorePreview` / `preview(archive)` in `GatewayBackupCodec.kt`, display the restored API key names and webhook URLs in `BackupSection.kt`'s `pendingRestore` dialog, and add a unit test in `GatewayBackupCodecTest.kt` — done when: `./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug` passes cleanly.

## Verify
```sh
ANDROID_HOME=/opt/homebrew/share/android-commandlinetools ./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

## Escalate when
- `:app:lintDebug` fails on pre-existing issues unrelated to this phase → stop, set `Status: needs-human — reason: pre-existing lintDebug failure: <details>`

## Log
- (append-only, one line per event)
- sub-task 1: added `deleteWebhooks` (default false) to `ApiKeys.regenerate` and a test for both values
- sub-task 2: regenerate dialog lists the key's webhooks with an unchecked delete box; security.md advises revoking a leaked key; events.md and admin.md updated
- sub-task 3: added `GatewayBackupCodec.preview`; the restore dialog lists key names and webhook URLs (5 each, then "and N more") and now scrolls; two tests added
- phase done: all sub-tasks done, Verify passed

## Evidence
- (append-only: command → observed result)
- `./gradlew :app:testDebugUnitTest --tests '*KeyAccessTest'` → BUILD SUCCESSFUL, 15 tests, 0 failures
- `./gradlew :app:compileDebugKotlin` → BUILD SUCCESSFUL; docs diff read against GatewayServer.kt:169-177 and AppAdminHost.kt:changeApiKey, consistent
- Verify: `ANDROID_HOME=/opt/homebrew/share/android-commandlinetools ./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug` → exit 0, BUILD SUCCESSFUL, 177 tests, 0 failures, no lint errors
- not checked: the two dialogs were compiled, not opened on a device or emulator
