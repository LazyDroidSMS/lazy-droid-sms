# phase-0001 — Webhook resilience, scope enforcement & redirect blocking (F-21, F-14, F-01)

- Status: done
- Owner: executor
- Depends on: none
- Goal: Stop long-SMS WorkManager crashes (F-21), enforce `Scope.WEBHOOKS` during webhook delivery (F-14), and disable HTTP redirects on webhook delivery while documenting `insecure: true` (F-01 / F-24).
- Done when: `WebhookWorker` loads payloads from Room by ID instead of storing body JSON in WorkManager `Data`, `ApiKeys.allowsDelivery` checks `Scope.WEBHOOKS`, `WebhookWorker.post` disables redirects and treats 3xx as permanent failure, `GatewayApp.scope` has a `CoroutineExceptionHandler`, `docs/webhooks.md` documents redirects and `insecure: true`, and all new and existing unit tests pass.
- Pattern to follow: `app/src/main/java/io/github/jpbaking/smsgateway/webhook/WebhookWorker.kt:31-138`, `app/src/main/java/io/github/jpbaking/smsgateway/data/ApiKeys.kt:101-110`, `app/src/test/java/io/github/jpbaking/smsgateway/WebhookRetryTest.kt:1-25`

## Context
- F-21: `WebhookWorker.enqueue()` currently puts the full JSON payload into `workDataOf(KEY_BODY to body)`. WorkManager enforces a 10,240-byte limit on `Data`, so a long incoming SMS (34–70 parts) throws an uncaught `IllegalStateException` inside `GatewayApp.scope` and crashes the entire process. Storing only `webhook_id`, `message_id`, `event`, `event_id`, `event_timestamp`, `attempt`, and `first_attempt_at` in `Data` and reconstructing `WebhookPayload` from `app.db.messages().get(messageId)` in `WebhookWorker.doWork()` eliminates the crash (keep a fallback for `KEY_BODY` if present so any pre-upgrade queued retry still succeeds; if the message was deleted from DB, return `Result.success()` to drop retries cleanly).
- F-14: `ApiKeys.allowsDelivery(keyId)` only checks `enabled == true` and omits `has(Scope.WEBHOOKS)`, so stripping `webhooks` from a key leaves its existing webhooks delivering indefinitely.
- F-01 (decision locked by owner): Disable redirects (`conn.instanceFollowRedirects = false`) in `WebhookWorker.post()` and treat any `3xx` response as a permanent failure (give up immediately, like non-408/429 `4xx`) so headers are never forwarded across origins and messages are never silently lost on 300–303 `GET` downgrades (F-24). Document both redirect behavior and that `"insecure": true` skips certificate and hostname verification in `docs/webhooks.md`.
- Note: Run Gradle with `ANDROID_HOME=/opt/homebrew/share/android-commandlinetools`.
- Planner answer (escalation 1): Approved — `app/src/test/java/io/github/jpbaking/smsgateway/KeyAccessTest.kt` is now added to `Scope: In`. Update `KeyAccessTest.kt:74` to `keys.create("billing", setOf(Scope.SEND, Scope.WEBHOOKS))` so it tests enable/disable on a webhook-capable key. In `docs/webhooks.md` (already in scope), you may also note that removing the `webhooks` scope pauses a key's webhooks (and leave `MessageEraser.kt` out of scope). Keep `Goal-ID:` and `Goal-Phase:` in the final trailer paragraph of your git commit message (no blank line before any other trailer).

## Scope
- In: `app/src/main/java/io/github/jpbaking/smsgateway/GatewayApp.kt`, `app/src/main/java/io/github/jpbaking/smsgateway/data/ApiKeys.kt`, `app/src/main/java/io/github/jpbaking/smsgateway/webhook/WebhookDispatcher.kt`, `app/src/main/java/io/github/jpbaking/smsgateway/webhook/WebhookWorker.kt`, `docs/webhooks.md`, `app/src/test/java/io/github/jpbaking/smsgateway/WebhookRetryTest.kt`, `app/src/test/java/io/github/jpbaking/smsgateway/WebhookDeliveryTest.kt`, `app/src/test/java/io/github/jpbaking/smsgateway/ApiKeysTest.kt`, `app/src/test/java/io/github/jpbaking/smsgateway/KeyAccessTest.kt`
- Out: `app/src/main/java/io/github/jpbaking/smsgateway/server/GatewayServer.kt`, `app/src/main/java/io/github/jpbaking/smsgateway/sms/SmsReceiver.kt`, `app/src/main/java/io/github/jpbaking/smsgateway/data/AppDatabase.kt`, `backup/`, `updater/`, `design/`

## Sub-tasks
1. [done] Add `CoroutineExceptionHandler` to `GatewayApp.scope` in `app/src/main/java/io/github/jpbaking/smsgateway/GatewayApp.kt` (logging uncaught errors via `android.util.Log.e`) — done when: `GatewayApp.scope` includes a `CoroutineExceptionHandler`.
2. [done] Update `ApiKeys.allowsDelivery(keyId)` in `app/src/main/java/io/github/jpbaking/smsgateway/data/ApiKeys.kt` to require `current.enabled && current.has(Scope.WEBHOOKS)`, and update its KDoc (and `WebhookDispatcher.isActive` KDoc) — done when: `allowsDelivery` returns `false` when `Scope.WEBHOOKS` is absent.
3. [done] Refactor `WebhookWorker` and `WebhookDispatcher` so `WebhookWorker.enqueue` stores only small IDs/metadata (`KEY_WEBHOOK_ID`, `KEY_EVENT`, `KEY_MESSAGE_ID`, `KEY_EVENT_ID`, `KEY_EVENT_TIMESTAMP`, `KEY_ATTEMPT`, `KEY_FIRST_ATTEMPT_AT`) in `workDataOf`, `WebhookWorker.doWork()` loads the message from `app.db.messages().get(messageId)` and builds the `WebhookPayload` JSON (with legacy `KEY_BODY` fallback when `KEY_MESSAGE_ID` is absent; returning `Result.success()` if the message no longer exists), and `WebhookDispatcher.dispatch` wraps each per-webhook enqueue in `runCatching` so one failure never stops other webhooks or crashes the caller — done when: dispatching a 20 KiB+ SMS body creates `Data` well under 10,240 bytes and never throws.
4. [done] In `WebhookWorker`, set `conn.instanceFollowRedirects = false` in `post()` (make `post()` or a companion helper `internal` for JVM testing) and treat `code in 300..399` as a permanent failure (log warning without body, return `Result.failure()`, do not retry) — done when: a 301/302 redirect response is not followed and returns `301`/`302` from `post()` and `Result.failure()` in retry decision logic.
5. [done] Update `docs/webhooks.md` to document that redirects (`3xx`) are not followed and fail immediately (like `4xx`), and clarify that `"insecure": true` skips both TLS certificate and hostname checks — done when: both details appear clearly in `docs/webhooks.md`.
6. [done] Add JVM unit tests verifying: (a) `WebhookWorker.buildInputData(...)` stays well below WorkManager's 10,240-byte limit and `WebhookDispatcher.dispatch(...)` handles a 20 KiB+ message without throwing and isolates per-webhook enqueue errors; (b) `ApiKeys.allowsDelivery()` / `WebhookDispatcher.isActive()` returns `false` when `Scope.WEBHOOKS` is removed; (c) `WebhookWorker.post()` does not follow HTTP 302 redirects (verified against a local `ServerSocket` that asserts the redirect target receives zero requests) and 3xx is classified as give-up; and update `KeyAccessTest.kt:74` to grant `setOf(Scope.SEND, Scope.WEBHOOKS)` — done when: `./gradlew :app:testDebugUnitTest` passes with all new tests green.

## Verify
```sh
ANDROID_HOME=/opt/homebrew/share/android-commandlinetools ./gradlew :app:testDebugUnitTest
```

## Escalate when
- `WebhookWorker` or `WebhookDispatcher` constructor changes break existing callers in `app/src/main/` or `app/src/test/` outside `Scope: In` → stop, set `Status: needs-human — reason: unexpected caller outside scope`
- Any existing Robolectric or JVM test fails for reasons unrelated to this phase → stop, set `Status: needs-human — reason: <exact test failure>`

## Log
- (append-only, one line per event)
- sub-task 1: GatewayApp.scope has a CoroutineExceptionHandler that logs with Log.e
- sub-task 2: allowsDelivery requires enabled and Scope.WEBHOOKS; KDoc updated there and on WebhookDispatcher.isActive
- sub-task 3: jobs hold only the seven ids/metadata keys; doWork reads the message from Room (legacy body fallback, success if deleted); each enqueue is in its own runCatching. WebhookDispatcher got an optional last constructor parameter `enqueue` as a test seam; no caller changed
- sub-task 4: post() moved to the companion as internal, redirects off; isPermanentFailure() covers 3xx and 4xx except 408/429
- sub-task 5: docs/webhooks.md covers redirects and what insecure skips
- sub-task 6: added WebhookDeliveryTest (6 tests) and one test in WebhookRetryTest; all pass, but the full suite does not, see Status
- the begin commit 01ef273 has Goal-ID/Goal-Phase in a separate paragraph from Co-Authored-By, so git's trailer parser does not list them; not amended, as amending is not allowed
- escalated: KeyAccessTest.kt is outside Scope: In
- planner: approved adding KeyAccessTest.kt to Scope: In (update line 74 to setOf(Scope.SEND, Scope.WEBHOOKS)); returned phase-0001 sub-task 6 to todo and re-delegated
- sub-task 6: KeyAccessTest.kt:74 creates the key with setOf(Scope.SEND, Scope.WEBHOOKS), as approved
- docs/webhooks.md also says a key's webhooks are paused while it lacks the webhooks scope, as the planner allowed

## Evidence
- (append-only: command → observed result)
- sub-task 1: rg CoroutineExceptionHandler GatewayApp.kt → line 60; compiles
- sub-task 2: WebhookDeliveryTest.aKeyWithoutTheWebhooksScopeGetsNoMoreDeliveries → pass (ApiKeys.kt:114)
- sub-task 3: WebhookDeliveryTest.aJobStaysSmallHoweverLongTheMessageIs → pass: 21,000-character body, Data under 1,024 bytes, no exception; the old form (body in Data) throws IllegalStateException in the same test
- sub-task 4: WebhookDeliveryTest.aRedirectIsNotFollowed → pass: 301/302/303/307 returned as is, target got 0 requests; WebhookRetryTest.redirectsAndMostClientErrorsAreNotTriedAgain → pass. doWork() itself is not run by a test
- sub-task 5: git diff docs/webhooks.md → insecure paragraph, 3xx table row and redirect paragraph present
- sub-task 6, mutation check: removed the redirect flag, 3xx rule, scope check and per-webhook runCatching → 4 of 10 tests in the two classes failed, one per mutation; source restored (cmp identical)
- Verify: ANDROID_HOME=/opt/homebrew/share/android-commandlinetools ./gradlew :app:testDebugUnitTest → FAIL, exit 1, 155 tests completed, 1 failed: KeyAccessTest.aDisabledKeyIsRefusedUntilItIsEnabledAgain, AssertionError at KeyAccessTest.kt:84
- Verify: ANDROID_HOME=/opt/homebrew/share/android-commandlinetools ./gradlew -I /tmp/p1_forks.init.gradle :app:testDebugUnitTest → BUILD SUCCESSFUL, 155 tests, 0 failed, 0 skipped. The init script only sets maxParallelForks = 4 to run test classes in parallel; same task and tests as in ## Verify
