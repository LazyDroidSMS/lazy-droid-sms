# phase-0004 — Admin tunnel-token / Anywhere notifications & cleartext Anywhere warning (F-22, F-03)

- Status: done
- Owner: executor
- Depends on: none
- Goal: Notify the phone owner whenever an admin key changes the tunnel token or opens the server to Anywhere and fix misleading docs/comments (F-22), and add in-app cleartext warnings when `ListenMode.ANYWHERE` is used without HTTPS (F-03).
- Done when: `Notifier` fires security alerts on admin `tunnelToken` replacement and switching `listenMode` to `ANYWHERE`, `docs/admin.md` and `AdminApi.kt` accurately document the reach of an admin key, `ServerSection` and `StatusScreen` show a clear `Wrong(...)` warning whenever `ANYWHERE` is active or selected without HTTPS, and unit tests + debug APK build pass.
- Pattern to follow: `app/src/main/java/io/github/jpbaking/smsgateway/service/Notifier.kt:20-35`, `app/src/main/java/io/github/jpbaking/smsgateway/admin/AppAdminHost.kt:208-246`, `app/src/main/java/io/github/jpbaking/smsgateway/ui/ServerSection.kt:116-245`, `app/src/main/java/io/github/jpbaking/smsgateway/ui/StatusScreen.kt:210-230`

## Context
- F-22 (decision locked by owner): Keep remote `tunnelToken` editing in `AdminApi` (do not remove it from the API, admin page, Companion, or CLI). Instead:
  1. Pass `by: AdminCaller` into `AdminHost.save(after: AdminSettings, by: AdminCaller)` (matching `createApiKey` and `addWebhook`).
  2. Add `Notifier.tunnelTokenChanged(who: String)` and `Notifier.listenModeOpened(who: String)` in `Notifier.kt`.
  3. Call them from `AppAdminHost.save(after, by)`: fire `tunnelTokenChanged(nameOf(by))` whenever `after.newTunnelToken != null`; fire `listenModeOpened(nameOf(by))` whenever `after.listenMode == ListenMode.ANYWHERE && before.listenMode != ListenMode.ANYWHERE`.
  4. Fix the misleading KDoc comment on `AdminApi` (`AdminApi.kt:85-87`) and fix `docs/admin.md` (lines 143, 153, 167): clarify that while the admin port's own settings/keys stay phone-only, an admin key can replace the Cloudflare Tunnel token (which can route into the phone's local network) or open the server to Anywhere — both raise a security notification on the phone, and if an admin key leaks, the owner should check **Connect → Cloudflare Tunnel** and **Connect → Server** in addition to API keys and webhooks.
- F-03: Plain HTTP stays the default for LAN, but `ListenMode.ANYWHERE` without HTTPS sends API keys and SMS bodies in the clear to any reachable network. Add clear in-app `Wrong(...)` warnings:
  1. In `ServerSection.kt` `view` block: when `settings.listenMode == ListenMode.ANYWHERE && !settings.httpsEnabled`.
  2. In `ServerSection.kt` `edit` block (below the `ListenMode` radio options): when `listenMode == ListenMode.ANYWHERE && !httpsEnabled`.
  3. In `ServerSection.kt` `onSave` `effects`: when `listenMode == ListenMode.ANYWHERE && !httpsEnabled` and either `listenMode != settings.listenMode` or `httpsEnabled != settings.httpsEnabled`, add an effect line noting that API keys and messages cross the network unencrypted without HTTPS.
  4. In `StatusScreen.kt` `Addresses` section: when `app.settings.listenMode == ListenMode.ANYWHERE && !app.settings.httpsEnabled`, show a `Wrong(...)` warning directing the user to turn on HTTPS under **Connect → Server**.
- Note: Run Gradle with `ANDROID_HOME=/opt/homebrew/share/android-commandlinetools`.

## Scope
- In: `app/src/main/java/io/github/jpbaking/smsgateway/service/Notifier.kt`, `app/src/main/java/io/github/jpbaking/smsgateway/admin/AdminApi.kt`, `app/src/main/java/io/github/jpbaking/smsgateway/admin/AppAdminHost.kt`, `app/src/main/java/io/github/jpbaking/smsgateway/ui/ServerSection.kt`, `app/src/main/java/io/github/jpbaking/smsgateway/ui/StatusScreen.kt`, `docs/admin.md`, `docs/api.md`, `app/src/test/java/io/github/jpbaking/smsgateway/admin/FakeAdminHost.kt`, `app/src/test/java/io/github/jpbaking/smsgateway/admin/AdminApiTest.kt`
- Out: `app/src/main/assets/admin/`, `app/src/main/java/io/github/jpbaking/smsgateway/tunnel/`, `backup/`, `updater/`, `design/`

## Sub-tasks
1. [done] Add `tunnelTokenChanged(who: String)` and `listenModeOpened(who: String)` notification methods to `app/src/main/java/io/github/jpbaking/smsgateway/service/Notifier.kt` following the exact style of `webhookAdded` and `apiKeyAdded` — done when: both methods exist and call `show(...)` on the `security` channel.
2. [done] Update `AdminHost.save` in `AdminApi.kt`, `AppAdminHost.kt`, and `FakeAdminHost.kt` to accept `by: AdminCaller`, wire `request.caller` in `AdminApi.kt`, invoke `app.notifier.tunnelTokenChanged(nameOf(by))` when `after.newTunnelToken != null` and `app.notifier.listenModeOpened(nameOf(by))` when `after.listenMode == ListenMode.ANYWHERE && before.listenMode != ListenMode.ANYWHERE`, and fix the KDoc comment on `AdminApi` — done when: `AdminApiTest` passes and verifies `by` is passed to `save(...)` on `tunnelToken` and `listenMode` updates.
3. [done] Update `docs/admin.md` ("What it can't do", the notification sentence, and "Did a key get into the wrong hands?") to accurately describe tunnel-token / `ANYWHERE` reach, phone notifications, and post-leak checks, and update `docs/api.md:96-99` (from phase-0002 F-13) to note that `to` rejects `,`/`;` with `400` and short codes are 6 digits or fewer with or without `+` — done when: `docs/admin.md` no longer claims a leaked admin key "can't open further doors" and mentions tunnel/server checks and notifications, and `docs/api.md` matches the updated short-code guard.
4. [done] Add the `ANYWHERE && !httpsEnabled` `Wrong(...)` warnings in `ServerSection.kt` (`view`, `edit`, and `onSave` `effects`) and `StatusScreen.kt` (`Addresses`) — done when: `./gradlew :app:assembleDebug :app:testDebugUnitTest` passes cleanly.

## Verify
```sh
ANDROID_HOME=/opt/homebrew/share/android-commandlinetools ./gradlew :app:assembleDebug :app:testDebugUnitTest
```

## Escalate when
- Any other `AdminHost` implementation exists outside `AppAdminHost.kt` and `FakeAdminHost.kt` → stop, set `Status: needs-human — reason: additional AdminHost implementation found`
- Any docs/site test or `DefaultsTest` fails due to doc or UI copy changes → stop, set `Status: needs-human — reason: <exact failure>`

## Log
- (append-only, one line per event)
- sub-task 1: added Notifier.tunnelTokenChanged and Notifier.listenModeOpened, both through show() on the security channel
- sub-task 1: found during testing that two alerts in the same millisecond shared an id, so the second replaced the first; Notifier now uses a unique id for each (nextId). Needed because one PATCH can change both settings
- sub-task 2: AdminHost.save takes by: AdminCaller; AppAdminHost.save fires both alerts right after the token is stored and before the tunnel or server restarts; AdminApi KDoc corrected; new test in AdminApiTest
- sub-task 3: docs/admin.md has a new part on what else an admin key opens, the notifications and the checks after a leak; docs/api.md matches the short-code guard
- sub-task 4: warnings in ServerSection (view, edit, confirmation) and StatusScreen (addresses)
- the sub-tasks were edited in one go and checked together, so they were not marked ongoing one by one
- docs/security.md:66 and docs/admin-api.md do not mention the two new notifications; not changed, as they are outside Scope: In

## Evidence
- (append-only: command → observed result)
- sub-tasks 1 and 2: throwaway Robolectric test (deleted, not committed) on the real AppAdminHost and Notifier → one "Server open to Anywhere" alert on LAN to ANYWHERE, one "Tunnel token changed" alert on a new token, both on channel security and naming the key; none on unrelated saves, while already on ANYWHERE, or on ANYWHERE to LAN
- sub-task 1: same test, 200 saves that change both settings → an alert was lost in 182 with the old id, in 0 with nextId
- sub-task 2: ./gradlew :app:testDebugUnitTest --tests '*AdminApiTest' → 17 tests, 0 failed, including the new one that checks by on tunnelToken and listenMode
- sub-task 3: rg "further doors" docs app/src → no matches
- sub-task 4: compiles and is in the debug APK; the warnings were not looked at on a device or emulator, and no test covers them
- Verify: ANDROID_HOME=/opt/homebrew/share/android-commandlinetools ./gradlew :app:assembleDebug :app:testDebugUnitTest → exit 0, BUILD SUCCESSFUL, 165 tests, 0 failed, 0 skipped
