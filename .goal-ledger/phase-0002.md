# phase-0002 — Short-code guard, MMS parser limits & BootReceiver hardening (F-13, F-16, F-17)

- Status: done
- Owner: executor
- Depends on: none
- Goal: Close the short-code bypass (F-13), prevent remote MMS `StackOverflowError` / OOM crashes (F-16), and lock down `BootReceiver` (F-17).
- Done when: `ShortCodes.isShortCode()` inspects only the network portion and enforces digit count even with leading `+`, `POST /api/v1/messages` rejects post-dial `,`/`;`, `MmsPdu` caps multipart nesting depth and total parts, `MmsDownloadedReceiver` caps `.pdu` size before reading, `BootReceiver` is `exported="false"` and validates `intent.action`, and unit tests cover all three fixes.
- Pattern to follow: `app/src/main/java/io/github/jpbaking/smsgateway/data/Scope.kt:38-47`, `app/src/test/java/io/github/jpbaking/smsgateway/ScopeTest.kt:47-55`, `app/src/main/java/io/github/jpbaking/smsgateway/defaultsms/mms/MmsPdu.kt:142-167`, `app/src/test/java/io/github/jpbaking/smsgateway/MmsPduTest.kt:79-91`

## Context
- F-13: `ShortCodes.isShortCode()` counts all digits in `to` and returns `false` whenever `to` starts with `+`. Appending post-dial characters (`12345;00`, `12345,00`) bypasses both `ShortCodes.isShortCode()` and Android's own premium-number prompt (`SmsUsageMonitor`), while Android telephony strips everything from `,`/`;` onward and sends to `12345`. Leading `+` on short digit counts (e.g. `+12345`) also bypassed the guard. Fix both layers: (1) `ShortCodes.isShortCode()` extracts the network portion before any `,` or `;` and returns `true` for `1..MAX_DIGITS` digits regardless of a leading `+`; (2) `POST /api/v1/messages` in `GatewayServer.kt` rejects `req.to` containing `,` or `;` with `400 Bad Request` (`badRequest("'to' cannot contain ',' or ';'")`). Note: existing `ScopeTest.kt:52` asserted `"+12345"` is `false` — update that expectation to `true`.
- F-16: `MmsPdu.multipart()` recurses without a depth cap, so a crafted MMS PDU (~27 KB, 5,000 nesting levels) triggers `StackOverflowError` which escapes `catch (e: MalformedPdu)` and crashes `GatewayApp`. Cap nesting depth at `MAX_MULTIPART_DEPTH = 8` and total extracted parts at `MAX_PARTS = 128` via `malformed(...)`. Also cap `.pdu` reads in `MmsDownloadedReceiver` at `MAX_PDU_BYTES = 16 * 1024 * 1024` (16 MiB) before `file.readBytes()`.
- F-17: `BootReceiver` is `android:exported="true"` in `AndroidManifest.xml` and ignores `intent.action`. System broadcasts `BOOT_COMPLETED` and `MY_PACKAGE_REPLACED` are delivered even when `android:exported="false"`. Set `android:exported="false"` and return early unless `intent.action` is `Intent.ACTION_BOOT_COMPLETED` or `Intent.ACTION_MY_PACKAGE_REPLACED`.
- Note: Run Gradle with `ANDROID_HOME=/opt/homebrew/share/android-commandlinetools`.

## Scope
- In: `app/src/main/java/io/github/jpbaking/smsgateway/data/Scope.kt`, `app/src/main/java/io/github/jpbaking/smsgateway/server/GatewayServer.kt`, `app/src/main/java/io/github/jpbaking/smsgateway/defaultsms/mms/MmsPdu.kt`, `app/src/main/java/io/github/jpbaking/smsgateway/defaultsms/mms/MmsReceiver.kt`, `app/src/main/java/io/github/jpbaking/smsgateway/service/BootReceiver.kt`, `app/src/main/AndroidManifest.xml`, `app/src/test/java/io/github/jpbaking/smsgateway/ScopeTest.kt`, `app/src/test/java/io/github/jpbaking/smsgateway/MmsPduTest.kt`, `app/src/test/java/io/github/jpbaking/smsgateway/KeyAccessTest.kt`
- Out: `app/src/main/java/io/github/jpbaking/smsgateway/sms/SmsSender.kt`, `app/src/main/java/io/github/jpbaking/smsgateway/defaultsms/DefaultSms.kt`, `backup/`, `updater/`, `design/`

## Sub-tasks
1. [done] Harden `ShortCodes` in `app/src/main/java/io/github/jpbaking/smsgateway/data/Scope.kt` to extract the network portion before `,` and `;` (`to.trim().substringBefore(',').substringBefore(';').trim()`) and return `true` when the digit count is `in 1..MAX_DIGITS` even with a leading `+`, and add a helper `ShortCodes.hasPostDial(to: String): Boolean = ',' in to || ';' in to` — done when: `ShortCodes.isShortCode` returns `true` for `"12345;00"`, `"12345,00"`, `"+12345"`, and `"+12345;00"`, and `false` for `"+639171234567"`, `"1234567"`, `""`, and `"abc"`.
2. [done] In `app/src/main/java/io/github/jpbaking/smsgateway/server/GatewayServer.kt` inside `post("/messages")`, reject `req.to` containing `,` or `;` via `badRequest(...)` before the short-code check — done when: `POST /api/v1/messages` returns 400 when `to` contains `,` or `;`.
3. [done] Update `app/src/test/java/io/github/jpbaking/smsgateway/ScopeTest.kt` (and `KeyAccessTest.kt` if appropriate) with unit tests for post-dial bypasses and `+` short codes — done when: tests pass and fail if either check is reverted.
4. [done] Add `MAX_MULTIPART_DEPTH = 8` and `MAX_PARTS = 128` enforcement in `MmsPdu.Reader.multipart(...)` in `app/src/main/java/io/github/jpbaking/smsgateway/defaultsms/mms/MmsPdu.kt` (calling `malformed(...)` when exceeded), and guard `file.length() in 1..MAX_PDU_BYTES` (`16 * 1024 * 1024`) before `file.readBytes()` in `MmsDownloadedReceiver` in `app/src/main/java/io/github/jpbaking/smsgateway/defaultsms/mms/MmsReceiver.kt` — done when: `MmsPdu.parse` returns `null` (no `StackOverflowError`) on 20-level and 5,000-level nested multiparts and >128 parts, while valid 2-level nested multiparts still parse.
5. [done] Add unit tests in `app/src/test/java/io/github/jpbaking/smsgateway/MmsPduTest.kt` covering 2-level valid nested multipart, 20-level and 5,000-level nested multipart returning `null` without throwing, and >128 parts returning `null` — done when: `:app:testDebugUnitTest --tests "*MmsPduTest"` passes.
6. [done] Set `android:exported="false"` on `.service.BootReceiver` in `app/src/main/AndroidManifest.xml`, and in `app/src/main/java/io/github/jpbaking/smsgateway/service/BootReceiver.kt` return immediately unless `intent.action` is `Intent.ACTION_BOOT_COMPLETED` or `Intent.ACTION_MY_PACKAGE_REPLACED` — done when: both files reflect the guard and `:app:testDebugUnitTest` passes.

## Verify
```sh
ANDROID_HOME=/opt/homebrew/share/android-commandlinetools ./gradlew :app:testDebugUnitTest
```

## Escalate when
- Changing `android:exported="false"` on `BootReceiver` triggers a Gradle manifest merger error or Robolectric manifest test failure → stop, set `Status: needs-human — reason: manifest merger/test error on BootReceiver`
- Any existing test expects `,` or `;` in `POST /api/v1/messages` `to` field → stop, set `Status: needs-human — reason: existing test relies on post-dial digits`

## Log
- (append-only, one line per event)
- sub-task 1: ShortCodes.isShortCode looks only at the part before , or ; and no longer exempts a leading +; added hasPostDial
- sub-task 2: POST /messages answers 400 to a , or ; in to, before the short-code check
- sub-task 3: two new tests in ScopeTest, one in KeyAccessTest that posts to the real GatewayServer; +12345 is now expected to be a short code
- sub-task 4: MmsPdu refuses more than 8 multipart levels and more than 128 parts in the whole message (multipart containers not counted); MmsDownloadedReceiver reads only files of 1 byte to 16 MiB
- sub-task 5: three new tests in MmsPduTest; also the exact limits, and parts spread over nested multiparts
- sub-task 6: BootReceiver is not exported and returns before touching anything unless the action is BOOT_COMPLETED or MY_PACKAGE_REPLACED; test for it is in KeyAccessTest, the only Robolectric test file in Scope: In
- removed app/schemas/, which Room writes during the build; it was not there at the start and is neither tracked nor ignored
- docs/api.md:98 still says a short code is "not starting with +"; not changed, as docs are outside Scope: In

## Evidence
- (append-only: command → observed result)
- sub-task 1: ./gradlew :app:testDebugUnitTest --tests '*ScopeTest' → BUILD SUCCESSFUL; all inputs named in the sub-task are asserted in ScopeTest.kt
- sub-task 2: KeyAccessTest.aShortCodeCannotBeReachedWithoutItsScope → pass: real HTTP requests, 400 for 5 numbers with , or ; with and without send:shortcode, 403 for 12345 and +12345 without it
- sub-task 3: mutation check: removing the route check, the network-portion cut, or bringing back the + exemption → 1, 1 and 3 failed tests; source restored (cmp identical)
- sub-task 4: MmsPduTest → pass: 9, 20 and 5,000 levels and 129 parts give null, 2 and 8 levels and 128 parts parse. The file-size guard in MmsDownloadedReceiver compiles but no test runs it
- sub-task 5: ./gradlew :app:testDebugUnitTest --tests '*MmsPduTest' → BUILD SUCCESSFUL; with the old MmsPdu.kt the two limit tests fail (9 completed, 2 failed)
- sub-task 6: KeyAccessTest.onlyTheSystemCanSetOffTheBootReceiver → pass; fails with the old receiver (KeyAccessTest.kt:248) and with the old manifest (KeyAccessTest.kt:233); no manifest merger error
- Verify: ANDROID_HOME=/opt/homebrew/share/android-commandlinetools ./gradlew :app:testDebugUnitTest → exit 0, BUILD SUCCESSFUL, 162 tests, 0 failed, 0 skipped
