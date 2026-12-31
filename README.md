<p align="center">
  <img src="brand/lazydroidsms-logo.svg" alt="" width="120">
</p>

<h1 align="center">LazyDroidSMS</h1>

**Turn a spare Android phone into an SMS gateway.** Send and receive text messages from your own apps
over a simple HTTP API, get webhooks for incoming SMS and delivery reports, and choose which SIM
sends each message. Everything runs on the phone: no cloud service, no subscription.

Until version 1.4.0 it was called **SMS Gateway for Android**, and its companion app **Gateway SMS**. Update as usual: they
are the same apps, and keep their settings and data.

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="docs/images/screens/status-dark.webp"><img src="docs/images/screens/status-light.webp" alt="The Status screen of LazyDroidSMS." width="230" height="485" loading="lazy"></picture>
  <picture><source media="(prefers-color-scheme: dark)" srcset="docs/images/screens/statistics-dark.webp"><img src="docs/images/screens/statistics-light.webp" alt="The Statistics screen, with a chart of the last 7 days." width="230" height="485" loading="lazy"></picture>
  <picture><source media="(prefers-color-scheme: dark)" srcset="docs/images/screens/companion-chat-dark.webp"><img src="docs/images/screens/companion-chat-light.webp" alt="A conversation in LDS Companion." width="230" height="485" loading="lazy"></picture>
</p>

[![CI](https://github.com/LazyDroidSMS/lazy-droid-sms/actions/workflows/ci.yml/badge.svg)](https://github.com/LazyDroidSMS/lazy-droid-sms/actions/workflows/ci.yml)
[![Latest release](https://img.shields.io/github/v/release/LazyDroidSMS/lazy-droid-sms?include_prereleases)](https://github.com/LazyDroidSMS/lazy-droid-sms/releases)
![Android 9+](https://img.shields.io/badge/Android-9%2B-3DDC84?logo=android&logoColor=white)
[![License](https://img.shields.io/badge/license-BSD--3--Clause-blue)](LICENSE)

## Features

- 📤 **Send SMS** with one HTTP call. Long messages are split and joined automatically
- 📥 **Receive SMS** as webhooks, signed with HMAC-SHA256 and retried for up to 3 days while your server is down
- 📡 **Live event stream** (Server-Sent Events) with replay after a dropped connection, for client apps
- 💬 **Companion app** for another phone: the texts of one or more gateways as conversations, with contact names and replies on the right SIM. It can manage them too. See [Companion app](docs/companion.md)
- 📱 **Optional default SMS app mode**: gets the one-time codes that Android 17 holds back from other apps, with a messaging app for the phone itself. See [Default SMS app](docs/default-sms-app.md)
- 📶 **Dual-SIM and multi-SIM**: pick the SIM per message, and see which SIM received each one
- ✅ **Delivery tracking**: `queued` → `sent` → `delivered` (or `failed`, with the reason)
- 🔑 **Named API keys**: one per app, each with only the permissions it needs, shown once, stored hashed, and recorded on every message
- 🚦 **Sending limits** for each key, on countries, length, and texts per minute and day, so that a leaked key can't run up a big bill. See [Sending limits](docs/security.md#sending-limits)
- 🛡️ **Local network only by default**: connections over mobile data or from public addresses are refused before the key is even checked
- 🔒 **Secrets encrypted** with the Android Keystore. Extra webhook headers (e.g. `Authorization`) are supported
- 💾 **Local database** with a retention policy and automatic compaction
- 🔐 **Optional HTTPS**, with a self-signed certificate, your own PEM files, or a PKCS#12 file
- 🌍 **Optional public access** through the built-in Cloudflare Tunnel: a fixed HTTPS address that
  works on mobile data, with no port forwarding
- 🖥️ **Optional admin page**: manage the phone from a browser elsewhere, with statistics, settings, API keys and webhooks. It has a port and keys of its own, and an [API](docs/admin-api.md) for your own programs. [`lds`](https://github.com/LazyDroidSMS/lds-cli) does the same from the command line, for several phones. See [Admin page](docs/admin.md)
- 🗄️ **Backup and restore**, by hand or on a schedule, also to move to another phone
- 🔄 **Updates in the app**, checked against the release's checksum. Automatic if you turn it on
- 🔋 Runs as a foreground service, survives reboots, works on **Android 9 and newer**
- ❓ **Help built in**: the **?** on every screen opens the matching page of the user guide

## How it works

<p align="center">
  <img src="docs/images/overview.svg" alt="Your app sends SMS through the phone's HTTP API. The phone sends and receives SMS on its SIMs, forwards events to your server as webhooks, and streams them live to the companion app." width="100%">
</p>

Your app talks to the phone over HTTP, and the phone does the texting on its own SIM cards. Incoming
SMS and status changes go back to you as webhooks, or live over the event stream. Sending a message
looks like this:

```mermaid
sequenceDiagram
    participant A as Your app
    participant G as LazyDroidSMS
    participant R as Recipient
    A->>G: POST /api/v1/messages {to, body, simSlot}
    G-->>A: 202 Accepted {id, status: queued}
    G->>R: SMS via chosen SIM
    G-->>A: webhook sms:sent
    R-->>G: delivery report
    G-->>A: webhook sms:delivered
```

## Download

| File | Install it on | What it is |
| --- | --- | --- |
| [`lazy-droid-sms-<version>.apk`](https://github.com/LazyDroidSMS/lazy-droid-sms/releases/latest) | The phone with the SIM cards | **LazyDroidSMS**, the gateway itself |
| [`lds-companion-<version>.apk`](https://github.com/LazyDroidSMS/lds-companion/releases/latest) | Another phone (optional) | **LDS Companion**, a messaging app for the gateway's texts. See [Companion app](docs/companion.md) |

To check a download, compare the output of `sha256sum lazy-droid-sms-*.apk` (macOS:
`shasum -a 256 lazy-droid-sms-*.apk`) with the release's `SHA256SUMS.txt`. Updates install over the
previous version and keep your settings and data. Both apps can also
[update themselves](docs/settings.md#updates). The other APKs of a release are for that: versions up to 1.4.0 look for
them under these names.

From version 1.9.0 on, you can also check that a download was built from this repository, with
[GitHub's own program](https://cli.github.com): `gh attestation verify lazy-droid-sms-*.apk -R LazyDroidSMS/lazy-droid-sms`.

## Quick start

1. Install `lazy-droid-sms-<version>.apk` on the phone. If Play Protect complains, see
   [Troubleshooting](docs/troubleshooting.md#the-install-is-blocked).
2. Open the app, **Grant permissions**, tap **Allow running in background**, then **Start**.
3. In **Connect → API keys**, tap **New key** and copy the key.
4. Send a message:

```sh
curl -X POST http://PHONE_IP:9000/api/v1/messages \
  -H "X-API-Key: sgw_your_key" -H "Content-Type: application/json" \
  -d '{"to": "+15551234567", "body": "Hello!", "simSlot": 0}'
```

Full walkthrough: **[Getting started](docs/getting-started.md)**.

## Documentation

The **[user guide](docs/README.md)** covers everything, and is also on the website at
**[lazydroidsms.lazyway.io](https://lazydroidsms.lazyway.io)**. The app's **?**
buttons open it at the right page.

- [Getting started](docs/getting-started.md): install, set up, send your first SMS
- [The app, screen by screen](docs/settings.md): every setting and its default
- [API reference](docs/api.md)
- [Webhooks](docs/webhooks.md): events, payloads, signature verification, retries
- [Event stream (SSE)](docs/events.md): live events for client apps
- [Companion app](docs/companion.md): the gateway's texts as chats on another phone
- [Dual-SIM and multi-SIM](docs/multi-sim.md)
- [HTTPS](docs/https.md): self-signed, pasted PEM, or PKCS#12 certificate
- [Public access (Cloudflare Tunnel)](docs/tunnel.md)
- [Default SMS app](docs/default-sms-app.md): every one-time code right away on Android 17, off by default
- [Admin page](docs/admin.md) and [its API](docs/admin-api.md): manage the phone from elsewhere, off by default
- [Security](docs/security.md): API keys, who can connect, how secrets are stored
- [Troubleshooting](docs/troubleshooting.md)

## Good to know

- **Distributed as an APK**, not on the Play Store. Google limits SMS permissions on Play to default
  SMS apps.
- **The phone must be reachable** from your systems: the same network, a VPN such as Tailscale, or
  the built-in [Cloudflare Tunnel](docs/tunnel.md) for a public HTTPS URL. By default it only
  accepts connections from the local network; see
  [Who can connect](docs/security.md#who-can-connect).

  <img src="docs/images/connect-options.svg" alt="Three ways to reach the gateway: the same Wi-Fi or LAN, a VPN such as Tailscale or WireGuard, or the Cloudflare Tunnel." width="100%">

- **A spare phone on a charger works best**, with a SIM plan that includes SMS and the app allowed
  to run in the background.
- The API is plain HTTP on your network unless you turn on [HTTPS](docs/https.md). Read
  [Security](docs/security.md) before exposing it.
- SMS costs whatever your carrier charges. Check your plan before sending in bulk.

## Roadmap

- Cloud relay: the phone connects out to a server over WebSocket/SSE, so it doesn't need to be
  reachable directly
- [Sending pictures and group messages, and targeting Android 17](docs/roadmap/default-sms-app.md): what's
  left of the default SMS app mode

## Contributing

Pull requests are welcome. See [CONTRIBUTING.md](CONTRIBUTING.md) for the setup, code layout and
release process.

## License

[BSD 3-Clause](LICENSE) © Joseph Baking
