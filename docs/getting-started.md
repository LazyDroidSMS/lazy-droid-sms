# Getting started

You need an Android phone running **Android 9 or newer** with at least one active SIM, and a computer
or server on the same network as the phone. Other ways to reach the phone, such as a VPN or the
Cloudflare Tunnel, can be added later: see
[How your systems reach the phone](README.md#how-your-systems-reach-the-phone).

Stuck on a screen? The **?** at the top of each screen in the app opens the page of this guide about
it.

```mermaid
flowchart LR
    A[Install APK] --> B[Grant permissions] --> C[Allow background] --> D[Start server] --> E[Create API key] --> F[Send a test SMS]
```

## 1. Install the APK

1. On the phone, open the [Releases page](https://github.com/LazyDroidSMS/lazy-droid-sms/releases) and download the latest `lazy-droid-sms-*.apk`.
2. Open it and allow installs from your browser or file manager when Android asks.

Google Play Protect is wary of any sideloaded app that uses SMS, so you may see a warning:

- **"Blocked by Play Protect"**: tap **More details**, then **Install anyway**.
- **No install option at all**: open Play Store → your profile → **Play Protect** → ⚙️, turn off
  **Scan apps with Play Protect**, install, then turn it back on. Installing over USB with
  `adb install lazy-droid-sms-….apk` also works.

See [Troubleshooting](troubleshooting.md#the-install-is-blocked) for other messages.

### Apps from unverified developers

**During 2027, Android starts to ask for one more step.** Google is making Android check who has made an app, also if it doesn't come
from Google Play. LazyDroidSMS isn't registered with Google. Once the check reaches your phone, Android only installs and
**updates** the app after you have allowed apps from unverified developers. You do that **once for each phone**, for all such apps:

1. Turn on the phone's **Developer options**, and allow apps from unverified developers there.
2. Confirm that nobody is telling you to do this, and restart the phone.
3. **Come back after a day.** Confirm with your fingerprint, face or PIN, and allow it for 7 days or indefinitely. For updates,
   choose indefinitely.
4. Install the app. Android still warns you that the developer is unverified: tap **Install anyway**.

You can turn **Developer options** off again afterwards. Installing over USB with `adb` works without any of this.

Google starts with a few app stores in January 2027, and adds other ways to install over several months, without a date for each country.
If you want to be ready, do it before you need it. This is what Google said in December 2026: see its
[questions and answers](https://developer.android.com/developer-verification/guides/faq#advanced-flow). The same goes for the
[companion app](companion.md).

## 2. Grant permissions

Open **LazyDroidSMS** and tap **Grant permissions**. The app needs:

| Permission | Why |
| --- | --- |
| SMS (send and receive) | To send messages and to see incoming ones |
| Phone | To list your SIM cards and choose which one sends |
| Notifications (Android 13+) | For the "gateway running" notification that keeps the server alive |

If a permission toggle is greyed out with **Restricted setting**, open App info → ⋮ → **Allow
restricted settings**, then grant it.

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="images/screens/first-start-dark.webp"><img src="images/screens/first-start-light.webp" alt="The app right after the install: the server is stopped, and there are buttons to grant permissions, create an API key and allow running in the background." width="250" height="527" loading="lazy"></picture>
</p>

## 3. Let it run in the background

Tap **Allow running in background**. Without this, battery optimization can pause the server
when the screen is off. Some brands (Xiaomi, Huawei, Oppo, Samsung) have their own extra battery
settings too. Look for "autostart" or "unrestricted battery" for LazyDroidSMS.

## 4. Start the server

On the **Status** tab, tap **Start**. A notification appears and the app shows the address to
use, for example `http://192.168.1.50:9000`. If the phone should come back up by itself after a
restart, turn on **Settings → Start on boot**.

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="images/screens/status-lan-dark.webp"><img src="images/screens/status-lan-light.webp" alt="The Status screen while the server runs, with the address http://192.168.1.50:9000 and a button to copy it." width="250" height="527" loading="lazy"></picture>
</p>

Check it from your computer:

```sh
curl -i http://192.168.1.50:9000/health
# HTTP/1.1 200 OK
```

`200` means the server is up. It says nothing else until you send an API key.

The computer has to be on the same network as the phone. By default the gateway refuses connections
from anywhere else, and anything arriving over mobile data. See
[Who can connect](security.md#who-can-connect).

## 5. Create an API key

In **Connect → API keys**, tap **New key** and give it a name that says who will use it, such as
`billing-app`. Copy the key right away: **it's shown only once**. If you lose it, tap
**Regenerate** to get a new one.

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="images/screens/new-key-dark.webp"><img src="images/screens/new-key-light.webp" alt="Creating an API key named booking-site, with a list of permissions to tick." width="250" height="527" loading="lazy"></picture>
  <picture><source media="(prefers-color-scheme: dark)" srcset="images/screens/key-once-dark.webp"><img src="images/screens/key-once-light.webp" alt="The new key, shown once, with a button to copy it." width="250" height="527" loading="lazy"></picture>
</p>

A new key can **send messages** and **read all messages**. The other permissions (following the
event stream, managing webhooks, sending to short codes) are off until you tick them, here or later
on the page of the key. Give each key only what it needs. See [Scopes](api.md#scopes).

It also starts with **[sending limits](security.md#sending-limits)**: only to the countries of your SIMs, 10 texts a minute and 200 in
24 hours. If you need more, open the key and tap **Change limits**.

Make one key per app or person. Every message you send records the name of the key that sent it.

With the key, `/health` also shows the version, which is a quick way to test it:

```sh
curl -H "X-API-Key: sgw_your_key_here" http://192.168.1.50:9000/health
# {"status":"ok","version":"1.0.0"}
```

## 6. Send your first SMS

```sh
GW=http://192.168.1.50:9000
KEY=sgw_your_key_here

curl -X POST $GW/api/v1/messages \
  -H "X-API-Key: $KEY" -H "Content-Type: application/json" \
  -d '{"to": "+15551234567", "body": "Hello from my SMS gateway"}'
```

The reply contains the message `id` and `"status": "queued"`. Check on it:

```sh
curl -H "X-API-Key: $KEY" $GW/api/v1/messages/MESSAGE_ID
```

The status moves to `sent`, and to `delivered` if your carrier sends delivery reports.

## Next steps

- Get incoming SMS pushed to your server: [Webhooks](webhooks.md)
- Pick which SIM sends: [Dual-SIM and multi-SIM](multi-sim.md)
- See everything the API can do: [API reference](api.md)
- Text from your everyday phone through the gateway: [Companion app](companion.md)
- Reach the gateway from outside your network: [Cloudflare Tunnel](tunnel.md)
- Encrypt the API on your network: [HTTPS](https.md)
- Look up any setting: [The app, screen by screen](settings.md)
