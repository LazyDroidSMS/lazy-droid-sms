# phase-0002 — Gateway API body limit, SSE scope, AccessPolicy, MMS MIME & logging/FLAG_SECURE hygiene (F-04, F-19, F-20, F-28)

- Status: done
- Owner: executor
- Depends on: none
- Goal: Add a 256 KiB request body limit to `GatewayServer` (F-04), close scope/notification/fail-closed edge cases (F-19), restrict MMS `ACTION_VIEW` MIME types (F-20), and apply `FLAG_SECURE` on secret display and host-only webhook logging (F-28).
- Done when: `GatewayServer` rejects >256 KiB bodies with 413 and requires `Scope.READ` for historical `lastEventId` SSE replay, `AccessPolicy` fails closed when `local == null` in `LAN` mode, `AppAdminHost.changeApiKey` notifies on scope escalation, `ThreadScreen` blocks unsafe MIME types for MMS `ACTION_VIEW`, `WebhookWorker` logs only URL host, `OnceDialog` sets `FLAG_SECURE` while visible, and unit tests cover all logic changes.
- Pattern to follow: `app/src/main/java/io/github/jpbaking/smsgateway/admin/AdminServer.kt:100-115`, `app/src/main/java/io/github/jpbaking/smsgateway/service/Notifier.kt:20-45`, `app/src/test/java/io/github/jpbaking/smsgateway/AccessPolicyTest.kt`, `app/src/test/java/io/github/jpbaking/smsgateway/KeyAccessTest.kt`

## Context
- F-04: `AdminServer` caps request bodies at `MAX_BODY = 256 * 1024` (returning 413), while `GatewayServer` uses unbounded `call.receive<T>()`. Add a 256 KiB body cap in `GatewayServer` (helper reading up to `MAX_BODY + 1` bytes via `call.receiveChannel().readRemaining(MAX_BODY + 1L)` and decoding with `apiJson`, returning `HttpStatusCode.PayloadTooLarge` with `ErrorDto("Request body is too large")` when exceeded; apply to `POST /messages` and `POST /webhooks`).
- F-19:
  1. `GET /api/v1/events`: when `lastEventId != null` and `!caller.has(Scope.READ)`, return `missingScope(Scope.READ, "Replaying past events")` (so an `events`-only key gets live events only, matching `Scope.EVENTS`'s description "live", while keys with `events` + `read` keep full replay). Check `EventStreamTest` / `KeyAccessTest` for any existing test that passes `lastEventId` without `Scope.READ` and update or escalate if needed.
  2. `AppAdminHost.changeApiKey`: pass `by: AdminCaller` into `AdminHost.changeApiKey(id, enabled, scopes, by)` (update `AdminApi.kt`, `AppAdminHost.kt`, `FakeAdminHost.kt`, `AdminApiTest.kt`). In `AppAdminHost.changeApiKey`, read the key's scopes before updating; if `scopes != null` adds any scope not previously held (`(scopes - before).isNotEmpty()`), fire `app.notifier.apiKeyScopesExpanded(nameOf(by), existing.name, added)` (new method on `Notifier.kt`).
  3. `AccessPolicy.allows`: in `LAN` mode, fail closed when `local == null` (`if (local == null || isCellular(AddressRanges.unmap(local))) return false`) because without knowing the local address, cellular interfaces cannot be excluded. Check `AccessPolicyTest.kt` first — if any existing test calls `allows(remote, local = null)` in `LAN` mode expecting `true`, update that test to pass a non-cellular local IP and add an explicit test asserting `local == null` returns `false` for non-loopback in `LAN` mode (loopback remote still returns `true` earlier!).
- F-20: In `defaultsms/ui/ThreadScreen.kt` (`AttachmentView`), add a pure helper `internal fun isSafeAttachmentMime(mime: String): Boolean` allowing safe media/document/contact types (`image/*`, `video/*`, `audio/*`, `text/plain`, `application/pdf`, `text/x-vcard`, `text/vcard`, `text/x-vcalendar`, `text/calendar`) and explicitly rejecting dangerous types (`application/vnd.android.package-archive`, `text/html`, `application/xhtml+xml`, `application/javascript`, `text/javascript`, etc.). When `!isSafeAttachmentMime(a.mimeType)`, do not fire `ACTION_VIEW` (show non-clickable text `"Attachment (${a.mimeType}) — can't be opened directly"`).
- F-28:
  1. `WebhookWorker.kt`: replace raw `$url` in `Log.w` messages with a host-only helper (`runCatching { URI(url).host }.getOrNull() ?: "webhook"`) so webhook URLs carrying tokens never land in logcat (matching `Notifier.webhookAdded`).
  2. `OnceDialog` (check where `OnceDialog` is defined — `ui/Common.kt` or `ui/ApiKeysSection.kt`): set `WindowManager.LayoutParams.FLAG_SECURE` on the dialog window while `OnceDialog` is displayed (`SecureFlagPolicy.SecureOn` in `DialogProperties(securePolicy = SecureFlagPolicy.SecureOn)` — Compose Material3 `AlertDialog` supports `DialogProperties(securePolicy = SecureFlagPolicy.SecureOn)` directly, zero activity-window side effects!).
- Also update `docs/api.md` (note `lastEventId` / `Last-Event-ID` requires `read` scope) and `docs/security.md` (mention admin scope-escalation notifications).
- Run Gradle with `ANDROID_HOME=/opt/homebrew/share/android-commandlinetools`.

## Scope
- In: `app/src/main/java/io/github/jpbaking/smsgateway/server/GatewayServer.kt`, `app/src/main/java/io/github/jpbaking/smsgateway/net/AccessPolicy.kt`, `app/src/main/java/io/github/jpbaking/smsgateway/service/Notifier.kt`, `app/src/main/java/io/github/jpbaking/smsgateway/admin/AdminApi.kt`, `app/src/main/java/io/github/jpbaking/smsgateway/admin/AppAdminHost.kt`, `app/src/main/java/io/github/jpbaking/smsgateway/defaultsms/ui/ThreadScreen.kt`, `app/src/main/java/io/github/jpbaking/smsgateway/webhook/WebhookWorker.kt`, `app/src/main/java/io/github/jpbaking/smsgateway/ui/Once.kt`, `docs/api.md`, `docs/security.md`, `app/src/test/java/io/github/jpbaking/smsgateway/AccessPolicyTest.kt`, `app/src/test/java/io/github/jpbaking/smsgateway/KeyAccessTest.kt`, `app/src/test/java/io/github/jpbaking/smsgateway/DefaultSmsTextTest.kt`, `app/src/test/java/io/github/jpbaking/smsgateway/admin/FakeAdminHost.kt`, `app/src/test/java/io/github/jpbaking/smsgateway/admin/AdminApiTest.kt`
- Out: `backup/`, `updater/`, `design/`, `app/src/main/assets/admin/`

## Sub-tasks
1. [done] Add 256 KiB request-body limit (`413 Payload Too Large`) to `POST /messages` and `POST /webhooks` in `GatewayServer.kt`, and require `Scope.READ` when `lastEventId != null` on `GET /events` (update `docs/api.md`) — done when: oversized POST bodies get 413 and `events`-only key with `lastEventId=0` gets 403 (`read` scope).
2. [done] Fail closed in `AccessPolicy.allows` when `local == null` in `LAN` mode (keeping loopback remotes allowed), and update/add tests in `AccessPolicyTest.kt` — done when: `AccessPolicy(ListenMode.LAN).allows(lanIp, null)` returns `false` and `allows(loopback, null)` returns `true`.
3. [done] Add `Notifier.apiKeyScopesExpanded`, pass `by: AdminCaller` to `AdminHost.changeApiKey` (`AdminApi.kt`, `AppAdminHost.kt`, `FakeAdminHost.kt`, `AdminApiTest.kt`), fire the alert when scopes are added, and update `docs/security.md` — done when: `AdminApiTest` verifies caller reaches `changeApiKey`.
4. [done] Add `isSafeAttachmentMime` allowlist in `defaultsms/ui/ThreadScreen.kt` (blocking APK/HTML/JS from `ACTION_VIEW`) with unit test in `DefaultSmsTextTest.kt`, switch `WebhookWorker.kt` log lines to host-only URLs, and locate `OnceDialog` to pass `DialogProperties(securePolicy = SecureFlagPolicy.SecureOn)` — done when: `:app:assembleDebug :app:testDebugUnitTest` passes with all new tests green.

## Verify
```sh
ANDROID_HOME=/opt/homebrew/share/android-commandlinetools ./gradlew :app:assembleDebug :app:testDebugUnitTest
```

## Escalate when
- `OnceDialog` lives in a file outside `Scope: In` → stop, set `Status: needs-human — reason: OnceDialog located at <path>`
- An existing `GatewayServer` / `EventStream` test outside `Scope: In` fails because `lastEventId` now requires `Scope.READ` or `AccessPolicy` rejects `local == null` → stop, set `Status: needs-human — reason: <exact test failure>`

## Log
- (append-only, one line per event)
- sub-task 1: GatewayServer reads POST bodies through receiveLimited (256 KiB, 413), /events needs read when an event id is sent, docs/api.md updated, 2 HTTP tests added to KeyAccessTest
- sub-task 2: AccessPolicy refuses non-loopback callers in LAN mode when the phone's own address is unknown; the AccessPolicyTest line that expected true for (192.168.1.5, null) became the test lanRefusesWhatArrivedAtAnUnknownAddress
- sub-task 3: Notifier.apiKeyScopesExpanded added, AdminHost.changeApiKey takes the caller, AppAdminHost notifies only when a scope is added, docs/security.md updated
- sub-task 4: isSafeAttachmentMime allowlist guards every ACTION_VIEW in AttachmentView, WebhookWorker logs only the URL's host (also inside error messages), OnceDialog uses SecureFlagPolicy.SecureOn; tests added to DefaultSmsTextTest and KeyAccessTest

## Evidence
- (append-only: command → observed result)
- sub-task 1: `./gradlew :app:testDebugUnitTest --tests '*KeyAccessTest' --tests '*EventStream*'` → BUILD SUCCESSFUL (aBodyOverTheLimitIsRefused: 413 one byte over the limit, 400 at the limit; pastEventsNeedTheReadScope: 403 with scope read for an events-only key, 200 without an id)
- sub-task 2: `./gradlew :app:testDebugUnitTest --tests '*AccessPolicyTest' --tests '*AccessGateTest' --tests '*TlsTest' --tests '*AdminServerTest' --tests '*AdminHttpsTest'` → BUILD SUCCESSFUL (allows(lanIp, null) false, allows(loopback, null) true)
- sub-task 3: `./gradlew :app:testDebugUnitTest --tests '*KeyAccessTest' --tests '*AdminApiTest'` → BUILD SUCCESSFUL (AdminApiTest: the caller reaches changeApiKey; KeyAccessTest: exactly one notification, naming the admin key, the API key and only the added scope)
- sub-task 4: `ANDROID_HOME=/opt/homebrew/share/android-commandlinetools ./gradlew :app:assembleDebug :app:testDebugUnitTest` → BUILD SUCCESSFUL, exit 0
- Verify: `ANDROID_HOME=/opt/homebrew/share/android-commandlinetools ./gradlew :app:assembleDebug :app:testDebugUnitTest` → BUILD SUCCESSFUL in 27s; 174 tests, 0 failures, 0 errors, 0 skipped. FLAG_SECURE and the attachment text were compiled, not looked at on a device
