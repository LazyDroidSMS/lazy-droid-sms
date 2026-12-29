# LazyDroidSMS user guide

LazyDroidSMS turns an Android phone into an SMS gateway for your own apps. Start with **Getting
started**, then read the other pages as you need them. In the app, the **?** at the top of each
screen opens the page about that screen.

<p align="center">
  <img src="images/overview.svg" alt="Your app sends SMS through the phone's HTTP API. The phone sends and receives SMS on its SIMs, forwards events to your server as webhooks, and streams them live to the companion app." width="100%">
</p>

| Page | What it covers |
| --- | --- |
| [Getting started](getting-started.md) | Install the APK, set up the phone, send your first SMS |
| [The app, screen by screen](settings.md) | What each screen shows, and every setting with its default |
| [API reference](api.md) | Every endpoint, with request and response examples |
| [Webhooks](webhooks.md) | Getting incoming SMS and delivery status pushed to your server, verifying signatures, retries |
| [Event stream (SSE)](events.md) | Optional live stream of the same events, for client apps that keep a connection open |
| [Companion app](companion.md) | A messaging app for another phone that shows and sends the gateway's texts, and can manage it |
| [Dual-SIM and multi-SIM](multi-sim.md) | Choosing which SIM sends a message, and telling which SIM received one |
| [HTTPS](https.md) | Serving the API over HTTPS with a self-signed, pasted or PKCS#12 certificate |
| [Public access (Cloudflare Tunnel)](tunnel.md) | Reaching the API from the internet, over mobile data, without opening ports |
| [Default SMS app](default-sms-app.md) | Optional: get every one-time code right away on Android 17, and text from the gateway phone |
| [Admin page](admin.md) | Optional: manage the gateway from a browser, with a port and keys of its own |
| [Admin API](admin-api.md) | The same from your own programs |
| [Security](security.md) | API keys and their permissions, who can connect, how secrets are stored |
| [Troubleshooting](troubleshooting.md) | Install blocks, messages stuck in `sending`, server not reachable, and more |

## Where to start

```mermaid
flowchart TD
    start([What do you want to do?]) --> send[Send SMS from my app or script]
    start --> recv[Get incoming SMS on my server]
    start --> chat[Text from another phone]
    start --> remote[Reach the gateway from outside my network]
    start --> manage[Manage the phone from my computer]
    send --> gs[Getting started] --> api[API reference]
    recv --> wh[Webhooks]
    recv -. "can't receive calls?" .-> ev[Event stream]
    chat --> comp[Companion app]
    remote --> tun[Cloudflare Tunnel]
    manage --> adm[Admin page]
    remote -. "or a VPN" .-> sec["Security: Who can connect"]
```

## How your systems reach the phone

Everything runs on the phone: the HTTP server, the message database, and the webhook queue. No cloud
service is involved, so your app and the phone must be able to reach each other. There are three
ways:

<p align="center">
  <img src="images/connect-options.svg" alt="Three ways to reach the gateway: the same Wi-Fi or LAN, a VPN such as Tailscale or WireGuard, or the Cloudflare Tunnel." width="100%">
</p>

1. **The same Wi-Fi or LAN.** Works with the default settings.
2. **A VPN** such as Tailscale or WireGuard, running on both the phone and your computer. For
   Tailscale, turn on **Also allow Tailscale addresses** under [Who can connect](security.md#who-can-connect).
3. **The built-in [Cloudflare Tunnel](tunnel.md)**, for a public HTTPS address that also works when
   the phone is on mobile data.

The gateway decides which of these it accepts under [Who can connect](security.md#who-can-connect).
Whichever you pick, every request still needs an [API key](security.md#api-keys).

## Getting help

- Check [Troubleshooting](troubleshooting.md) first.
- Found a bug, or have an idea? Open an [issue](https://github.com/LazyDroidSMS/lazy-droid-sms/issues),
  with your phone model, Android version and the app version (**Settings → About & help**).
- Security problems: please use a [private advisory](https://github.com/LazyDroidSMS/lazy-droid-sms/security/advisories/new)
  instead.
