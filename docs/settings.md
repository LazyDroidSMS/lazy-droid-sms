# The app, screen by screen

What each screen of the gateway app shows and what each setting does, with its default. The **?**
at the top of every screen in the app opens the matching part of this guide.

```mermaid
flowchart LR
    app([LazyDroidSMS]) --> status[Status]
    app --> messages[Messages]
    app --> statistics[Statistics]
    app --> connect[Connect]
    app --> settings[Settings]
    connect --> server[Server]
    connect --> tunnel[Cloudflare Tunnel]
    connect --> keys[API keys]
    connect --> hooks[Webhooks]
    connect --> sse[Event stream]
    connect --> admin[Admin page]
    settings --> sms[Default SMS app]
    settings --> storage[Storage]
    settings --> backup["Backup & restore"]
    settings --> updates[Updates]
    settings --> about["About & help"]
```

The header of every screen is green while the server runs, and grey while it's stopped.

Cards with an **Edit** button are read-only until you tap it. Nothing changes until you tap **Save**, and
changes that restart the server or affect who can connect ask you to confirm first. **Cancel**, or
Back with unsaved changes, asks before throwing them away.

## Status

The home screen. It doesn't change any settings.

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="images/screens/status-dark.webp"><img src="images/screens/status-light.webp" alt="The Status screen: 13 texts received, 14 sent and 1 failed today, the two addresses of the API, and the SIM card." width="250" height="527" loading="lazy"></picture>
</p>

- **The header** says if the server runs and from where it can be reached, with **Start** and **Stop**.
  If the server couldn't start, for example because another app uses the port, the reason is shown
  below.
- **Needs attention**: anything that stops the gateway from working well, each with a button that
  fixes it. For example: no API keys yet, battery optimization still on, HTTPS on without a
  certificate, or keys from an older version that should be [reviewed](security.md#keys-from-before-permissions-existed).
- **Today**: how many texts were received, sent and failed since midnight.
- **Reach the API at**: the addresses to use while it runs, such as `http://192.168.1.50:9000`, and
  the tunnel's public URL once it's connected, each with a button to copy it. In **Tunnel only** mode
  no local address is shown, because nothing on the network can connect.
- **SIM cards**: each active SIM with its `simSlot` and `subscriptionId`, the values the API uses to
  [pick a SIM](multi-sim.md), and what went through it today.
- **What the app needs**: processor, memory and storage right now. Tap it for more.

## Messages

The latest 200 messages, newest first, filtered by **All**, **Received** or **Sent**. Each one
shows the number, the SIM, its [status](api.md#message-status), and for sent messages the name of
the API key that sent it. Use [`GET /api/v1/messages`](api.md#get-apiv1messages) for older ones.

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="images/screens/messages-dark.webp"><img src="images/screens/messages-light.webp" alt="The Messages screen: received and sent texts, each with its status and a bin." width="250" height="527" loading="lazy"></picture>
</p>

This is the gateway's own log. If LazyDroidSMS is the [default SMS app](default-sms-app.md), a button at
the top opens **LDS Messages**, where you read and write texts as conversations.

### Deleting texts

Tap the bin on a text to delete it from the gateway for good. It then isn't in the API any more, and neither in the events
that are kept for the [event stream](events.md). Apps that follow the stream are told to load their messages again.

- **Only here:** the phone's own messages keep their copy. If LazyDroidSMS is the default SMS app, you can delete both
  [in LDS Messages](default-sms-app.md#lds-messages).
- **From another phone:** [LDS Companion](companion.md#manage-a-phone) can delete texts too, if it manages this one. API keys can't.
- **Not while it's being sent.** Wait until its status is `sent` or `failed`.
- **What has left the phone stays there:** at your webhooks, in apps that keep their own copy, and in
  [backups](#backup-and-restore). A webhook delivery that waits for another try is still sent.
- The text no longer counts in the [statistics](#statistics).

## Statistics

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="images/screens/statistics-dark.webp"><img src="images/screens/statistics-light.webp" alt="The Statistics screen: sent texts of the last 7 days as a chart, and how many of them were delivered." width="250" height="527" loading="lazy"></picture>
</p>

What the gateway did in the last 24 hours, 7 days or 30 days:

- **Texts**: how many were sent, received and failed. Tap a number to see it in the chart, and a
  column to read it. **SMS parts sent** is what carriers count: a long text is several SMS.
- **Did they arrive?**: delivered, sent without a delivery report, and failed. Not every carrier
  sends reports.
- **Sent by**: which API key sent how much.
- **SIM cards**: received and sent for each SIM.
- **Why texts failed**: the reasons, most frequent first.
- **What the app needs**: how much of the phone's processor, memory and storage LazyDroidSMS uses
  right now, with the Cloudflare Tunnel. **What it needed over time** shows the same as a chart. While
  the server or the admin page runs, the app measures it every 5 minutes, and keeps that for 31 days.

The texts are counted from the messages on the phone, so the statistics go back only as far as
[messages are kept](#storage). Everything is counted on the phone, and nothing is sent anywhere.

## Connect

Shows whether this phone, the local network and the internet can reach the API right now, and leads
to the pages below: [Server](#server), [Cloudflare Tunnel](#cloudflare-tunnel),
[API keys](#api-keys), [Webhooks](#webhooks), [Event stream](#event-stream) and
[Admin page](#admin-page).

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="images/screens/connect-dark.webp"><img src="images/screens/connect-light.webp" alt="The Connect screen: this phone, the local network and the internet can reach the API. Below are the ways in and the apps that use it." width="250" height="527" loading="lazy"></picture>
</p>

## Server

| Setting | Default | What it does |
| --- | --- | --- |
| **Who can connect** | Local network | Which connections are let in at all, before the API key is checked: **Tunnel only**, **Local network** or **Anywhere**. See [Who can connect](security.md#who-can-connect) |
| **HTTP port** | `9000` | The plain HTTP port, from 1024 to 65535. If you use the [Cloudflare Tunnel](tunnel.md), point it at this port |
| **Serve HTTPS** | Off | Encrypts the API on the network. Other devices can then [only use HTTPS](https.md#plain-http-when-https-is-on). Needs a certificate first. See [HTTPS](https.md) |
| **HTTPS port** | `9443` | Must differ from the other ports |

### Ports

New installations use these ports since version 1.8.0. **An update doesn't move them:** if you installed an older version, you keep
the ones that you have, so that your apps and the routes of your tunnel go on working. The app always shows the right address.

| What | Since 1.8.0 | Before |
| --- | --- | --- |
| API, HTTP | `9000` | `8080` |
| API, [HTTPS](https.md) | `9443` | `8443` |
| [Admin page](admin.md), HTTP | `9001` | `8088` |
| Admin page, HTTPS | `9444` | `8444` |

You can change them at any time, those of the admin page on [its own page](#admin-page). Then also change the service URLs of your
[tunnel](tunnel.md) at Cloudflare, and the addresses in your apps.

### Certificate

**Set up** (later **Replace**) offers three ways to get a certificate for HTTPS: generate a
**self-signed** one, **paste a certificate and key** (PEM), or pick a **PKCS#12 file**. The card
then shows who it's for, when it expires, and its SHA-256 fingerprint, which clients such as the
[companion app](companion.md#self-signed-certificates) compare before trusting it. See
[HTTPS](https.md).

## Cloudflare Tunnel

The built-in [Cloudflare Tunnel](tunnel.md), which gives the API a public HTTPS address without
opening ports.

| Setting | Default | What it does |
| --- | --- | --- |
| **Enable tunnel** | Off | Starts the tunnel whenever the server or the [admin page](admin.md) runs. Turning it on asks you to confirm, since it makes the API reachable from the internet |
| **Tunnel token** | none | The token from the Cloudflare dashboard. Stored encrypted. **Remove token** deletes it |

Once it's connected, the card shows the public address of the API, and that of the admin page if the tunnel leads there too. The app
learns them from Cloudflare, so there is nothing to type.

The **Log** card shows what cloudflared is doing, which helps when a token is rejected or the
tunnel won't connect.

## API keys

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="images/screens/api-keys-dark.webp"><img src="images/screens/api-keys-light.webp" alt="The API keys screen: five keys with their names, and when each was last used." width="250" height="527" loading="lazy"></picture>
</p>

Every app or person that uses the API gets its own key. **New key** asks for a name and the
permissions, then shows the key **once**. Tap a key to:

- switch it off and on again with **Let it in**,
- change **What it may do**, which applies at once,
- change its **Sending limits**: countries, length, and how many texts, see [Sending limits](security.md#sending-limits),
- **Regenerate** it: a new value under the same name, and the old one stops working,
- **Revoke** it: deletes the key and the webhooks it added.

| Permission | API scope | Default for a new key |
| --- | --- | --- |
| Send messages | `send` | On |
| Read all messages | `read` | On |
| Follow the event stream | `events` | Off |
| Manage its own webhooks | `webhooks` | Off |
| Send to short codes | `send:shortcode` | Off |

See [API keys](security.md#api-keys) and [Scopes](api.md#scopes).

## Webhooks

- **Webhooks** lists every webhook, whether it was added here or through the API, with the key that
  added it. Switch one off to pause it, or **Delete** it. **Add webhook** asks for a URL and the
  events, then shows its signing secret once.
- **API keys can't change webhooks** (off by default) stops the API from adding or removing them. Then
  only this phone and its [admin page](admin.md) can. Older versions call it **Manage webhooks on this
  phone only**.
- **Webhook retries**: how long to keep retrying a webhook that fails.

| Setting | Default | What it does |
| --- | --- | --- |
| **Retry interval** | 300 s | The longest wait between attempts, at least 10 seconds |
| **Give up after** | 72 h | Hours from the first attempt, from 1 to 720 (30 days) |

See [Webhooks](webhooks.md).

## Event stream

| Setting | Default | What it does |
| --- | --- | --- |
| **Serve the event stream** | On, but off if you updated from a version before 1.7.0 | Serves `GET /api/v1/events`, a live stream of the same events webhooks get. Needed for live updates in the [companion app](companion.md) |

While it's on, the card shows how many clients are connected. Only keys with the permission **Follow the event stream** can use it. See [Event stream](events.md).

## Admin page

Manage the gateway from the browser of another device. See [Admin page](admin.md).

| Setting | Default | What it does |
| --- | --- | --- |
| **Admin page** | Off | Opens it, on this phone and through the tunnel. **Stop** on the Status screen leaves it open |
| **Local network** | Off | Also lets devices on the same Wi-Fi, Ethernet or VPN open it, whatever **Who can connect** says |
| **Admin keys** | none | Who can sign in. Each key is shown once, can be switched off or revoked, and either has full access or is [read-only](admin.md#a-key-that-can-only-read) |
| **Port** | `9001` | Plain HTTP. Point the tunnel's hostname for the admin page at it |
| **HTTPS port** | `9444` | For the local network, once **Serve HTTPS** is on |

## Settings

| Setting | Default | What it does |
| --- | --- | --- |
| **Look** | Auto | Dark, light, or like the phone |
| **Start on boot** | Off | Starts the server, and opens the [admin page](admin.md) if that's on, after the phone restarts or the app updates |

The rows below lead to the pages that follow.

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="images/screens/settings-dark.webp"><img src="images/screens/settings-light.webp" alt="The Settings screen: look, start on boot, default SMS app, storage, backup and updates." width="250" height="527" loading="lazy"></picture>
</p>

## Default SMS app

Off by default. Makes LazyDroidSMS the phone's messaging app, so that one-time codes arrive right away on
Android 17. **Turn on** explains what you give up, then Android asks you to confirm. See
[Default SMS app](default-sms-app.md).

## Storage

| Setting | Default | What it does |
| --- | --- | --- |
| **Keep messages for** | 30 days | Once a day, older messages are deleted and the database is compacted. `0` keeps them forever. Messages still being sent are always kept |

The **Database** card shows how much space the app's database uses. **Clean up now** runs the daily
cleanup straight away.

## Backup and restore

A backup is one `.zip` file with everything in the app: settings, messages, webhooks, API keys, the
tunnel token and the HTTPS certificate. **It isn't encrypted**, so keep it somewhere only you can
read. See [Security → Backups](security.md#backups).

| Setting | Default | What it does |
| --- | --- | --- |
| **Backup folder** | Not set | Where backups are saved. You pick it the first time you make one |
| **Scheduled backups** | Off | Makes a backup every day, week or month |
| **Keep last backups** | 5 | Deletes the oldest backups in the folder above this number, including ones you made by hand. To keep one, copy it somewhere else |

**Restore** checks the file, shows what's in it, and then replaces everything in the app. If the
server was running, it stops for a moment and comes back with the restored settings. If the restore
fails, your current data stays and the server comes back too. You can restore on another phone:
the API keys keep working, so your systems only need the new address.

A message that was still being sent when the backup was made is restored as **failed**, not sent
again. Check with the recipient before you resend it.

## Updates

**Check for updates** looks for a newer [release](https://github.com/LazyDroidSMS/lazy-droid-sms/releases)
on GitHub. Then either open its release page, or use **Download in app**. The app compares the
download with the release's SHA-256 checksum, makes a [backup](#backup-and-restore), and installs
it. Android asks you to allow installs from this app first.

**Auto-update** (off by default) does this by itself every day, week or month:

- On Android 12 and newer it installs updates without asking. On older versions it downloads them
  and notifies you.
- It never installs a new major version, such as 2.0.0, by itself.
- If the backup or the install fails, nothing changes and you get a notification.
- **Only on Wi-Fi** (on by default) makes it wait for Wi-Fi, or another network that Android doesn't
  treat as metered. Turn it off to also use mobile data: a download is up to about 60 MB.
  **Check for updates** works on any network.

During 2027, Android starts to block updates of apps from unverified developers, also those made in the app, until you allow them. See
[Apps from unverified developers](getting-started.md#apps-from-unverified-developers).

The server comes back after an update made in the app if it was running before, even with **Start on
boot** off. The app only contacts GitHub when you check, or when auto-update is on.

## About and help

The app's version (include it when you [report a problem](https://github.com/LazyDroidSMS/lazy-droid-sms/issues)),
and links to this guide, the [troubleshooting](troubleshooting.md) page and the source code.
