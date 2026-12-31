# phase-0003 — TlsFrontend connection accounting & per-IP DoS hardening (F-15)

- Status: done
- Owner: executor
- Depends on: none
- Goal: Fix `TlsFrontend` half-close connection-accounting leak, bound its thread pool, enforce a per-IP connection cap, and ensure `stop()` shuts down cleanly (F-15 / F-28).
- Done when: `TlsFrontend` decrements active and per-IP counters only after both directions close, uses a bounded `ThreadPoolExecutor`, enforces `maxConnectionsPerIp`, closes cleanly on `stop()`, and `TlsTest` verifies both the half-close accounting fix and per-IP limit.
- Pattern to follow: `app/src/main/java/io/github/jpbaking/smsgateway/tls/TlsFrontend.kt:26-171`, `app/src/test/java/io/github/jpbaking/smsgateway/TlsTest.kt:106-174`

## Context
- F-15 has two verified DoS flaws in `TlsFrontend`:
  1. `handle()` decrements `active` in `finally` as soon as the client→backend `copy()` finishes (e.g. client half-closes its write side), while the backend→client response thread in `Executors.newCachedThreadPool()` remains alive holding both sockets and a thread. When clients leave large responses unread, this bypasses `maxConnections = 64` for unbounded sockets and threads.
  2. `maxConnections = 64` is global (not per-IP), so one unauthenticated peer can occupy all 64 slots (15 s handshake / 5 min idle timeout) and lock out all legitimate HTTPS API and Admin clients.
- Fix design (already decided):
  - Add constructor parameter `private val maxConnectionsPerIp: Int = 16` (with default `16`, preserving binary/source compatibility for existing callers; clamp effective per-IP cap to `maxConnectionsPerIp.coerceIn(1, maxConnections)`).
  - Track per-IP active counts in a `ConcurrentHashMap<String, AtomicInteger>` keyed by `client.inetAddress?.hostAddress ?: ""`. Acquire both global (`active`) and per-IP slots in `acceptLoop` (rolling back the global increment if the per-IP cap is exceeded or submission fails), and remove zero-count map entries safely on release (e.g. `perIp.compute(ip) { _, v -> if (v == null || v.decrementAndGet() <= 0) null else v }`).
  - Release the connection slot (global + per-IP) **exactly once**, ONLY after BOTH directions (client→backend and backend→client) have finished and both sockets are closed (for example, using an `AtomicInteger(2)` completion counter when the response task is launched, or releasing directly if handshake/connect fails before launching the response task; wrap in an idempotent `AtomicBoolean` guard so double-release is impossible).
  - Replace `Executors.newCachedThreadPool(daemonThreads())` with a bounded `ThreadPoolExecutor(0, maxConnections * 2 + 2, 60L, TimeUnit.SECONDS, SynchronousQueue(), daemonThreads())` so thread count is strictly bounded.
  - Ensure `stop()` closes `serverSocket`, closes all tracked `connections` sockets, and shuts down the executor without hanging even if a peer is not reading.
- Note: Run Gradle with `ANDROID_HOME=/opt/homebrew/share/android-commandlinetools`.

## Scope
- In: `app/src/main/java/io/github/jpbaking/smsgateway/tls/TlsFrontend.kt`, `app/src/test/java/io/github/jpbaking/smsgateway/TlsTest.kt`
- Out: `app/src/main/java/io/github/jpbaking/smsgateway/service/GatewayService.kt`, `app/src/main/java/io/github/jpbaking/smsgateway/tls/TlsMaterial.kt`, `backup/`, `updater/`, `design/`

## Sub-tasks
1. [done] Refactor `TlsFrontend` in `app/src/main/java/io/github/jpbaking/smsgateway/tls/TlsFrontend.kt` to add `maxConnectionsPerIp: Int = 16`, track per-IP counts in `ConcurrentHashMap`, replace `newCachedThreadPool` with a bounded `ThreadPoolExecutor(0, maxConnections * 2 + 2, 60L, TimeUnit.SECONDS, SynchronousQueue(), daemonThreads())`, and decrement global + per-IP counters exactly once only after both copy directions complete and sockets close — done when: code compiles cleanly and `TlsTest` existing tests pass.
2. [done] Add unit test in `app/src/test/java/io/github/jpbaking/smsgateway/TlsTest.kt` verifying that with `maxConnections = 2` (and `maxConnectionsPerIp = 2`), 2 clients that send a request, half-close output, and leave a large backend response unread hold all 2 slots so a 3rd connection is refused immediately, and once those 2 close, a new request succeeds — done when: test passes reliably without flakiness or hanging on `frontend.stop()`.
3. [done] Add unit test in `app/src/test/java/io/github/jpbaking/smsgateway/TlsTest.kt` verifying per-IP cap (`maxConnections = 4`, `maxConnectionsPerIp = 2`): 2 concurrent connections from `127.0.0.1` succeed while a 3rd concurrent connection from `127.0.0.1` is refused, and after closing one, a subsequent connection succeeds — done when: `:app:testDebugUnitTest --tests "*TlsTest"` passes.

## Verify
```sh
ANDROID_HOME=/opt/homebrew/share/android-commandlinetools ./gradlew :app:testDebugUnitTest --tests "*TlsTest" && ANDROID_HOME=/opt/homebrew/share/android-commandlinetools ./gradlew :app:testDebugUnitTest
```

## Escalate when
- `frontend.stop()` hangs during tests when a client leaves a large TLS response unread and cannot be resolved cleanly within `TlsFrontend.kt` → stop, set `Status: needs-human — reason: TlsFrontend.stop() hang details`
- Any existing caller of `TlsFrontend` outside `TlsFrontend.kt` / `TlsTest.kt` fails to compile → stop, set `Status: needs-human — reason: caller compilation error`

## Log
- (append-only, one line per event)
- sub-task 1: TlsFrontend counts per address, uses a bounded ThreadPoolExecutor and frees a slot once, after both directions; new parameter is last, so no caller changes. stop() also drops a socket that is stuck in a write (SO_LINGER 0, only then) and catches one that is accepted while it runs
- sub-task 2: test halfClosedClientsKeepTheirSlotUntilTheAnswerIsDone; it waits until the answer is really stalled, and also checks that stop() returns within 2 s while a client does not read
- sub-task 3: test oneAddressCannotTakeAllConnections; it runs from 127.0.0.1 only, so that another address still gets in was checked once with a temporary test over the LAN address (not committed, it depends on the network of the machine)

## Evidence
- (append-only: command → observed result)
- sub-task 1: ./gradlew :app:testDebugUnitTest --tests "*TlsTest" → BUILD SUCCESSFUL with the existing tests
- sub-task 2: with the slot freed early, as before, the test fails at "still counted"; without SO_LINGER 0 it fails at "stop() hangs" (desktop Java waits for the TLS write lock; more than 3 s without it, 0 ms with it); source restored (cmp identical)
- sub-task 3: without the per-address limit the test fails at "over the limit"; the temporary LAN test passed, and failed when a refused connection did not give its global slot back
- sub-tasks 2 and 3: ./gradlew :app:testDebugUnitTest --tests "*TlsTest" --rerun → BUILD SUCCESSFUL 3 times in a row with the final code
- Verify: both commands of the Verify block → exit 0, BUILD SUCCESSFUL twice, 164 tests, 0 failed, 0 skipped
