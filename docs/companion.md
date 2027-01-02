# Companion app (LDS Companion)

**LDS Companion**, called Gateway SMS until version 1.4.0, is a small messaging app for *another* phone. It shows the gateway's texts as
conversations, like a normal SMS app, and sends and replies through the gateway. It has
[a repository of its own](https://github.com/LazyDroidSMS/lds-companion), and installs next to the gateway app as its own app.

It can be connected to [several gateway phones](#several-phones), and can also [manage them](#manage-a-phone) if you want.

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="images/screens/companion-list-dark.webp"><img src="images/screens/companion-list-light.webp" alt="LDS Companion: the conversations of the gateway, with names from the contacts." width="250" height="527" loading="lazy"></picture>
  <picture><source media="(prefers-color-scheme: dark)" srcset="images/screens/companion-chat-dark.webp"><img src="images/screens/companion-chat-light.webp" alt="A conversation with sent and received texts, each sent one marked as delivered." width="250" height="527" loading="lazy"></picture>
</p>

It only ever shows the gateway's messages. It doesn't read, send or mix in the SMS of the phone it
runs on.

```mermaid
flowchart LR
    subgraph other[Your everyday phone]
        comp[LDS Companion<br/>companion app]
    end
    subgraph gw[Gateway phone]
        api[LazyDroidSMS<br/>API + event stream]
        sims[SIM 1 / SIM 2]
    end
    comp -- "send, load messages" --> api
    api -- "live events" --> comp
    api --- sims
    sims <--> people((The people<br/>you text))
```

## What it does

- **Conversations** with each number, newest first, with unread counts. Names and photos come from
  the phone's contacts when the number is saved there (it asks for the contacts permission; without
  it, numbers are shown).
- **Threads** with sent and received bubbles, day separators, and each sent message's status
  (`Sending…`, `Sent`, `Delivered`, or `Not sent`, tap to retry). Touch and hold a message to copy it, or to
  [delete it](#delete-texts) if you manage the phone.
- **Reply and start new chats**: pick a contact, a recent conversation, or type a number.
- **SIM picked for you**: a reply goes out on the SIM the newest *received* message in that
  conversation came in on, so the other side sees the reply from the number they texted. Without a
  received message it uses the SIM last sent from, then the gateway's default SMS SIM. Tap the SIM
  chip above the text box to choose another one for that conversation. See
  [Which SIM a reply uses](#which-sim-a-reply-uses).
- **Live updates while it's open** through the [event stream](events.md). There is no background
  service: nothing is connected while the app is closed, and when it's opened again the stream
  replays what was missed (`Last-Event-ID`), or the app reloads. If the gateway's event stream is
  off, the app refreshes every 15 seconds while it's open instead.
- **Several phones**, each with its own conversations. See [Several phones](#several-phones).
- **Managing**: status, statistics, API keys, webhooks and settings of the gateway. It's off until you set it up. See
  [Manage a phone](#manage-a-phone).
- **A header that says how things are**: green while it's connected to the gateway, and grey while it
  isn't. **Settings → Look** switches between dark, light, and like the phone.

## Set up

1. On the gateway phone, create an API key for this phone, e.g. `my-phone`
   (**Connect → API keys → New key**). Tick **Send messages**, **Read all messages** and, for
   live updates, **Follow the event stream**. Leave the other permissions off: the app doesn't use
   them.
   The key starts with [sending limits](security.md#sending-limits), which also count for what you write in the app. If you text
   people abroad or a lot, open the key and raise them.
2. For live updates, **Connect → Event stream** has to be on too. It is, unless the gateway was first installed before version 1.7.0.
3. Install the companion APK on the other phone (Android 9 or newer). Download the latest
   `lds-companion-*.apk` from the
   [Releases page](https://github.com/LazyDroidSMS/lds-companion/releases) of the companion app. Its versions are
   apart from the gateway's. If Android blocks it, see [Install the APK](getting-started.md#1-install-the-apk).
4. Enter the gateway URL and the API key, and tap **Save**. The app checks both before saving.
   If the gateway's URL is behind [Cloudflare Access](tunnel.md#protect-with-cloudflare-access)
   with a service token, tap **Show** next to **Cloudflare Access** and enter the **Client ID** and **Client
   secret** as well.

| Gateway URL | When |
| --- | --- |
| `http://192.168.1.50:9000` | Both phones on the same Wi-Fi, plain HTTP |
| `https://192.168.1.50:9443` | Same Wi-Fi, gateway [serving HTTPS](https.md) |
| `https://sms.example.com` | Through the [Cloudflare Tunnel](tunnel.md), from anywhere |

To change any of this later, open **Settings**, tap the phone, and then **Name and connection**.

Typing just `192.168.1.50:9000` or `sms.example.com` works too: an IP address gets `http://`,
a host name gets `https://`, and so do the usual ports for HTTPS, such as `9443`.

With an `http://` address the app shows a warning: the API key and your messages cross the network
unencrypted, so anyone on the same Wi-Fi could read them. Use it on a network you trust, or turn on
[HTTPS](https.md) on the gateway.

The gateway's default **Local network** mode only accepts connections from the same network. To use
the app from elsewhere, connect through the [Cloudflare Tunnel](tunnel.md) or a VPN. See
[Who can connect](security.md#who-can-connect).

## Several phones

To add one, open **Settings → Connect to another phone**. It needs its own address and API key. Give each phone a name, such as
`Office`, so that you can tell them apart. Without one, the app shows the address.

- With more than one phone, there is a switch above the conversations. Each phone has its own, and what you've read is kept
  apart too. The number next to a name says how many conversations have something new.
- While the app is open, it stays connected to all of them. So a new text on another phone shows up right away.
- **A text goes out from the phone that its conversation belongs to.** The conversation says which one that is.
- To remove a phone from the app, tap it under **Settings**, then **Forget this phone**. Its messages stay on the gateway. Its API key
  still works until you revoke it there.

## Manage a phone

The app can also do what the [admin page](admin.md) in the browser does: show how the gateway is doing and its statistics, start and
stop the server, create and revoke API keys, add webhooks, change most settings and the tunnel, make a backup, and install an update.
The gateway phone needs version 1.5.0 or newer, and 1.9.0 for the [sending limits](security.md#sending-limits) of API keys.

This is a second connection, with an address and a key of its own. Without it, the app only handles messages.

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="images/screens/companion-manage-dark.webp"><img src="images/screens/companion-manage-light.webp" alt="LDS Companion managing the gateway named Bakery: today's texts, its addresses, the SIM card, and a button to stop it." width="250" height="527" loading="lazy"></picture>
</p>

1. On the gateway phone, turn on **Connect → Admin page**, and **Local network** there to reach it from the same network. Tap **New
   admin key**, and name it after the phone that will use it. With a [read-only key](admin.md#a-key-that-can-only-read), the app shows
   everything and can't change anything.
2. In the companion app, open **Settings**, tap the phone, and then **Set it up**.
3. Enter the address of the admin page and the admin key, and tap **Save**. The port isn't that of the messages: it's 9001, or 9444
   with HTTPS, unless you changed it or [installed the gateway before version 1.8.0](settings.md#ports).
4. If the admin page has [HTTPS](https.md) with a self-signed certificate, the app shows its fingerprint, unless it's the
   one that you already trust for the messages. Compare it with the one in the gateway app under **Connect → Admin page → Certificate**, and tap **Trust** only if they match.

To manage the phone from anywhere, give the admin page a hostname of its own on the [tunnel](admin.md#from-anywhere), and
protect it with Cloudflare Access. The app signs in there with a service token: tap **Show** next to **Cloudflare Access** to enter it.

> **An admin key with full access is worth as much as your whole inbox**, because it can create API keys that read every text. The app stores it
> encrypted, and leaves it out of its backups. If you lose the phone with the app, revoke its admin key on the gateway phone.

- Every question before a change names the phone, so that you don't stop the wrong one.
- If you regenerate the API key that the app itself uses, it takes over the new one. If you revoke it, the conversations of that phone
  stop until you enter another.
- What the [admin page can't do](admin.md#what-it-cant-do), the app can't do either, for example set up HTTPS or create admin keys.
- **Stop managing it here** makes the app forget the admin key, and keeps the conversations.

### Delete texts

Touch and hold a text, and tap **Delete**. The app asks first, and names the phone. This needs the admin key, because an API key
can't delete, and version 1.7.0 or newer on the gateway phone.

- The text is deleted from the gateway for good, and it disappears from every other companion app that is connected.
- The gateway phone's own messages keep their copy, and so do [backups, webhooks and other apps](settings.md#deleting-texts).
- A text that is still being sent can't be deleted yet.

## How it stays up to date

```mermaid
sequenceDiagram
    participant C as LDS Companion
    participant G as LazyDroidSMS
    Note over C: You open the app
    C->>G: GET /api/v1/events, with Last-Event-ID if it has one
    alt first start, or nothing to replay from
        C->>G: GET /api/v1/messages and /api/v1/sims
    else it was here before
        G-->>C: Events it missed while closed
    end
    G-->>C: New messages and status changes, live
    C->>G: POST /api/v1/messages (your reply)
    Note over C: You leave the app: it disconnects
```

Without the event stream (turned off on the gateway, or a key without **Follow the event stream**),
the app loads messages every 15 seconds while it's open instead.

## Which SIM a reply uses

```mermaid
flowchart TD
    reply([You send a message]) --> chip{Did you pick a SIM<br/>with the SIM chip?}
    chip -- yes --> picked[That SIM]
    chip -- no --> recv{Has this person<br/>texted the gateway?}
    recv -- yes --> same[The SIM their newest<br/>message came in on]
    recv -- no --> sent{Have you texted<br/>them before?}
    sent -- yes --> last[The SIM you last<br/>sent from]
    sent -- no --> def[The gateway's default<br/>SMS SIM, or SIM 1]
```

## Self-signed certificates

A gateway serving HTTPS with its own self-signed certificate isn't trusted by Android. So the first
time you connect to it, the app shows that certificate's SHA-256 fingerprint and asks. Compare it with
the one in the gateway app under **Connect → Server → Certificate**, and tap **Trust** only if they
match. This comes before anything else: the API key is only sent to a phone that you trust.

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="images/screens/server-dark.webp"><img src="images/screens/server-light.webp" alt="In the gateway app: the certificate with its SHA-256 fingerprint." width="250" height="527" loading="lazy"></picture>
  <picture><source media="(prefers-color-scheme: dark)" srcset="images/screens/companion-trust-dark.webp"><img src="images/screens/companion-trust-light.webp" alt="In LDS Companion: the question whether to trust the certificate, with the same fingerprint." width="250" height="527" loading="lazy"></picture>
</p>

The app then trusts exactly that certificate (it's pinned), whatever IP address or host name it's
reached by, plus anything Android trusts anyway, such as the tunnel's certificate. If the gateway
gets a new certificate, the app stops connecting. Tap **Save** under **Settings**, the phone, **Name and
connection**, to compare the new fingerprint.

## Good to know

- The API key and any Cloudflare Access service-token credentials are stored encrypted with the
  Android Keystore, and are left out of Android's own backups and of the copy it makes when you move
  to a new phone. Enter them again there, or restore a backup made in the app.
- **Settings → Backup & restore** saves the addresses of all phones, their API keys, any Cloudflare Access
  credentials and what you've read to a `.zip` file. Admin keys aren't in it. It isn't encrypted, so keep it somewhere only
  you can read. See [Security → Backups](security.md#backups).
- **Settings → Updates** works as in the gateway app. See [Updates](settings.md#updates).
- The app never follows a redirect. If the address you entered answers with one, the app says so
  and sends the API key and Access headers nowhere else. Enter the gateway's own URL.
- Without the **Follow the event stream** permission the key can't open the stream, and the app
  refreshes every 15 seconds while it's open instead.
- The app loads the newest 500 messages, and **Load older messages** fetches more.
- Messages the app sends are recorded on the gateway under its API key's name.

## Troubleshooting

| What you see | What to do |
| --- | --- |
| "Can't reach the gateway" | Check that the gateway's server is running and that this phone can reach it: on the same Wi-Fi, over a VPN, or through the [tunnel](tunnel.md). Over mobile data, only the tunnel works by default. See [I can't reach the server](troubleshooting.md#i-cant-reach-the-server) |
| "The gateway didn't accept the API key" | The key was revoked, regenerated or switched off on the gateway. Create a new one there, and enter it under **Settings**, the phone, **Name and connection** |
| "The gateway's certificate isn't trusted" | The gateway has a new certificate, or one this phone was never told to trust. Tap **Save** under **Settings**, the phone, **Name and connection**, compare the fingerprint it shows with the one in the gateway app, and tap **Trust** if they match |
| "The address answered with a redirect" | The URL doesn't point at the gateway itself, for example a login page or a different port. Enter the address the gateway shows on its **Status** tab |
| "Cloudflare Access refused the request" | The gateway URL is behind Cloudflare Access and the service token is missing, wrong, expired, or not matched by a **Service Auth** policy. Under **Settings**, tap the phone and its connection, then **Show** next to **Cloudflare Access**, and check the **Client ID** and **Client secret** |
| "No live updates, so this refreshes every 15 seconds" | Turn on **Connect → Event stream** on the gateway, and give this phone's key the **Follow the event stream** permission |
| "The admin page isn't at this address" | The admin page has its own port, usually 9001, and has to be on under **Connect → Admin page** on the gateway phone. The address and port of the messages don't work for it |
| "The phone doesn't answer" while managing it | Check that **Local network** is on under **Connect → Admin page** on the gateway phone, and that this phone is on the same network. With HTTPS on, the local network can only use the HTTPS port |
| "This key isn't accepted there" | An admin key starts with `sga-`. API keys, which start with `sgw_`, only work for messages |
| A `403` error when sending or loading | The key lacks a permission. On the gateway, open it under **Connect → API keys** and switch on **Send messages** and **Read all messages** |
| "This API key may only send to …", "may send … texts a minute" or something similar | One of the key's [sending limits](security.md#sending-limits) stopped the text. On the gateway, open the key under **Connect → API keys** and tap **Change limits** |
| Numbers instead of names | Allow the contacts permission. The card at the top of the list offers it again |
