# Contributing

Thanks for helping out! Bug reports, fixes and ideas are all welcome.

- **Bugs and ideas:** open an [issue](https://github.com/LazyDroidSMS/lazy-droid-sms/issues). For bugs,
  include the phone model, Android version, app version (shown at the bottom of the app), and what
  you sent and got back.
- **Security problems:** please use a [private advisory](https://github.com/LazyDroidSMS/lazy-droid-sms/security/advisories/new),
  not a public issue.

## Development setup

You need **JDK 25** and the **Android SDK**. Android Studio installs the SDK and can download the JDK.

```sh
git clone https://github.com/LazyDroidSMS/lazy-droid-sms
cd lazy-droid-sms
./gradlew assembleDebug        # APK in app/build/outputs/apk/debug/
./gradlew testDebugUnitTest    # unit tests
./gradlew :app:lintDebug       # Android Lint
```

Local builds may leave generated Room schema JSON files under `app/schemas/`; don't commit them.

The APK bundles cloudflared for the [Cloudflare Tunnel](docs/tunnel.md) feature. CI builds it from
source; locally it's optional. Without it the app still builds and runs, and the tunnel section says
it isn't available. To include it, install **Go** and the **Android NDK**, then:

```sh
ANDROID_NDK_HOME=/path/to/ndk scripts/build-cloudflared.sh   # writes app/src/main/jniLibs/
```

The cloudflared version and commit are pinned in `scripts/cloudflared-version.txt` and
`scripts/cloudflared-commit.txt`; update both together.

Debug builds install as a separate app (`io.github.jpbaking.smsgateway.debug`), so they can sit next
to a release build on the same phone. SMS needs a real phone with a SIM. The emulator can fake
incoming SMS, but it can't send real ones.

Texts reach the app twice when it is the default SMS app, and each has one job. `SMS_RECEIVED` always
feeds the gateway's database and webhooks. `SMS_DELIVER` only saves to the phone's message store and
notifies. Keep it that way, or texts are stored or sent to webhooks twice.

## How the code is organised

```
app/src/main/java/io/github/jpbaking/smsgateway/
├── GatewayApp.kt        app-wide singletons (database, settings, SMS, webhooks)
├── data/                Room database, DAOs, settings, API keys, SecretBox (Keystore encryption)
├── server/              Ktor HTTP API (GatewayServer), its JSON types (Dto), and the SSE EventStream
├── admin/               the admin port: its server, API, and the host that connects both to the app
├── service/             foreground service that keeps the server and the admin port alive, boot receiver
├── tunnel/              runs the bundled cloudflared, restarts it on network changes and crashes
├── sms/                 sending per SIM, receiving, sent/delivered callbacks, SIM listing
├── defaultsms/          optional default SMS app mode: phone message store, MMS, notifications, screens
├── webhook/             webhook dispatch, signing, and the retrying WorkManager worker
├── maintenance/         daily retention purge and database compaction
├── stats/               counts texts for the statistics, and measures what the app itself needs
└── ui/                  Jetpack Compose screens
```

```mermaid
flowchart TB
    subgraph Transport
        server[server/GatewayServer<br/>Ktor CIO]
        future[future: cloud relay client<br/>SSE / WebSocket]:::planned
    end
    subgraph Core
        sender[sms/SmsSender]
        receiver[sms/SmsReceiver<br/>sms/SmsStatusReceiver]
        sims[sms/SimRepository]
        hooks[webhook/WebhookDispatcher<br/>+ WebhookWorker]
        keys[data/ApiKeys]
    end
    db[(Room database)]
    wm[[WorkManager]]

    server --> keys & sender & sims & db
    future -.-> sender & db
    receiver --> db --> hooks --> wm
    sender --> db
    classDef planned stroke-dasharray: 5 5
```

The look is in `design/` (`:design`): colors, symbols, the bubble, headers, cards and charts. It started
as a copy of the one of [LazyDroidHost](https://github.com/LazyDroidHost/lazy-droid-host/tree/main/design)
and knows nothing about the gateway. The companion app uses it too, with cyan headers, so that
nobody mixes the two up.

- Always do both looks, dark and light. Colors come from `Theme.kt` and nowhere else.
- Received and sent have the same two colors everywhere. They are checked for color blindness, and for
  contrast with the cards. Check again before you change one.
- Green and red news always come with a symbol and a word. Grey means that the server is
  stopped, or in the companion that it isn't connected.
- A chart only repeats what is also there as text.

The admin page is in `app/src/main/assets/admin/`: plain JavaScript without a build step or libraries. It
started as a copy of the one of LazyDroidHost.

- Its colors and symbols are copies of those in `design/`, and its permission texts of those in `Scope`. Tests
  compare them, so change both.
- Text from outside only ever becomes text. No `innerHTML`, no inline scripts or styles: the page's rules for the
  browser forbid them.
- `AdminApi` knows nothing about Android. What it needs is in `AdminHost`, so its tests run without a phone.
- The admin port's own settings and keys must stay out of its API.

The companion app is in [a repository of its own](https://github.com/LazyDroidSMS/lds-companion). It has copies of
`design/`, `backup/` and `updater/`. Their home is here: change them here, and then run
`scripts/copy-shared.sh <folder of lds-companion>`. Nothing in them may depend on one of the two apps.

The SMS, storage and webhook code doesn't know about HTTP, so another transport, such as the planned
cloud relay, can sit next to `GatewayServer` without changing it.

## Guidelines

- **Android 9 (API 28) is the minimum.** Guard newer APIs with `Build.VERSION.SDK_INT` checks.
- **Keep it dependency-light.** Prefer the Android SDK and the libraries already in use (Ktor, Room,
  WorkManager, kotlinx.serialization) over adding new ones.
- **Never store secrets in plaintext.** Use `SecretBox` for values the app must read back, and a hash
  for values it only checks (like API keys).
- **Database changes** need a version bump in `AppDatabase` and a `Migration`, so existing installs
  keep their data.
- **API changes** should stay backwards compatible within `/api/v1`. Update [docs/api.md](docs/api.md)
  or [docs/admin-api.md](docs/admin-api.md) in the same pull request. New parts of the admin API also get a name in
  `ADMIN_FEATURES`, so that clients can tell what a phone can do.
- **The apps link to the docs.** The **?** buttons open pages in `docs/` by file name and heading
  anchor: `Tab.help` and `SettingsPage.help` in the gateway, and `openHelp(...)` calls in
  [LDS Companion](https://github.com/LazyDroidSMS/lds-companion). If you rename a docs page or one of those headings,
  update the links there too. New settings belong in [docs/settings.md](docs/settings.md).
- **Diagrams** are Mermaid blocks in the Markdown, which GitHub renders. The graphics in
  `docs/images/` are hand-written SVG in the apps' colours: edit them as text, and keep the `<title>`
  and `<desc>` up to date for screen readers.
- **The website** at <https://lazydroidsms.lazyway.io> is built from `site/` (the landing
  page, styles and build script) and `docs/` (the user guide, rendered as is). The guide's page
  order comes from the table in `docs/README.md`, and a new page must be listed there or the build
  fails. Preview it with `cd site && npm install && npm run serve`, then open
  <http://localhost:4000>. Pushes to `main` that touch `docs/` or `site/` publish it.
- **Plans** for items on the README's roadmap are in `docs/roadmap/`. They aren't part of the user guide
  or the website.
- Add unit tests for logic that doesn't need a phone (signing, retry timing, parsing, and so on).
- Follow the Kotlin [coding conventions](https://kotlinlang.org/docs/coding-conventions.html).

## Pull requests

1. Branch from `main`.
2. Make sure `./gradlew assembleDebug testDebugUnitTest :app:lintDebug` passes. CI runs the same on every pull request.
3. Describe what changed and how you tested it, including on which phone if it touches SMS.
4. CI attaches a debug APK to every pull request, so reviewers can install and try it.

## Releases (maintainers)

Pushing a version tag builds a signed APK, `lazy-droid-sms-<tag>.apk`, checks which key signed it, and publishes
it on the [Releases page](https://github.com/LazyDroidSMS/lazy-droid-sms/releases) with a `SHA256SUMS.txt`.

Up to 1.4.0 the apps were called SMS Gateway and Gateway SMS, came from one release, and looked for updates here. So
each release also has `sms-gateway-<tag>.apk`, which is the same file, and the newest LDS Companion as
`gateway-sms-companion-<tag>.apk`. The workflow gets that one from
[its own releases](https://github.com/LazyDroidSMS/lds-companion/releases), so publish there first if both are due.

| Tag | Published as |
| --- | --- |
| `v0.2.0-dev.1`, `v0.2.0-alpha.1`, `v0.2.0-beta.1` | Pre-release |
| `v1.0.0` | Full release |

```sh
git checkout main && git pull
git tag v0.1.0-beta.1
git push origin v0.1.0-beta.1
```

The version name comes from the tag. The version code is the workflow run number, which only ever
grows, so every release installs over the previous one. LDS Companion has versions of its own, but the same signing
key, because it comes from this repository. The in-app help of a release opens the docs at its own tag, so fix docs
before tagging; builds without a tag (local, CI, debug) open `main`.

**If the release build fails with `429 Too Many Requests`**, a server such as Maven Central has refused a download. Release
builds download everything fresh, because they use no caches. Nothing is published then, and the tag stays valid, so run the
same build again: `gh run rerun <run id>`. Don't move the tag or make a new one.

### One-time signing setup

Android installs an update only if it's signed with the same key as the installed app, so every
release must use the same keystore. Create it once and **back it up somewhere safe**: if it's lost,
users have to uninstall and reinstall.

```sh
keytool -genkeypair -v -keystore release.jks -alias smsgateway \
  -keyalg RSA -keysize 4096 -validity 10000
```

Add these repository secrets, either in Settings → Secrets and variables → Actions, or with
[`gh`](https://cli.github.com/). Run this from the folder that contains `release.jks`:

```sh
REPO=LazyDroidSMS/lazy-droid-sms

# macOS
base64 -i release.jks | gh secret set SIGNING_KEYSTORE_BASE64 -R $REPO
# Linux
base64 -w0 release.jks | gh secret set SIGNING_KEYSTORE_BASE64 -R $REPO

gh secret set SIGNING_KEYSTORE_PASSWORD -R $REPO   # the password you gave keytool
gh secret set SIGNING_KEY_ALIAS -R $REPO           # smsgateway
gh secret set SIGNING_KEY_PASSWORD -R $REPO        # same password: keytool's PKCS12 keystores use one password

gh secret list -R $REPO                            # should list all four
```

## License

By contributing, you agree that your contributions are licensed under the project's
[BSD 3-Clause License](LICENSE).
