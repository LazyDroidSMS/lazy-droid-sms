# Admin page

A page to manage the gateway from the browser of another device, without picking up the phone. It's part of
the app, has a port of its own, and is **off until you turn it on**.

With it you can start and stop the server, see the statistics and what needs attention, create and revoke API
keys, add webhooks, change most settings, make a backup, and update the app. It shows no messages. To read and
send texts from elsewhere, use the [companion app](companion.md), which can also
[do all of this](companion.md#manage-a-phone) from another phone.

> **An admin key is worth as much as your whole inbox.** Whoever has one can create an API key that reads every
> text, one-time codes included. Only give it to somebody who may read them all. For a program that only watches the
> phone, make a [read-only key](#a-key-that-can-only-read).

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="images/screens/web-statistics-dark.webp"><img src="images/screens/web-statistics-light.webp" alt="The admin page in a browser: the statistics of the last 7 days, with a chart, the delivery reports and which API key sent how much." width="760" loading="lazy"></picture>
</p>

## Turn it on

In the app, under **Connect → Admin page**:

1. Turn on **Admin page**.
2. Tap **New admin key**, and name it after who or what will use it, for example `my-laptop`. Choose **Full access** to
   manage the phone, or [**Read-only**](#a-key-that-can-only-read) to only watch it. The app shows the key
   **once**, such as `sga-7k3m-…`. Copy it, or type it on the other device. Capitals and dashes don't matter.
3. Choose how to get there:

| From | How |
| --- | --- |
| The phone itself | Open `http://localhost:9001` in its browser |
| Your own network | Turn on **Local network** on the same page. The app shows the address, for example `http://192.168.1.50:9001`. [Older installations](settings.md#ports) have other ports |
| Anywhere | Through your Cloudflare Tunnel, see [below](#from-anywhere) |

Open the address and enter the key.

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="images/screens/admin-dark.webp"><img src="images/screens/admin-light.webp" alt="The Admin page in the app: the switch to turn it on, the addresses to open, and the switch for the local network." width="250" height="527" loading="lazy"></picture>
</p>

## Who can open it

```mermaid
flowchart LR
    browser([Browser with an admin key]) --> lan{From where?}
    lan -- the phone itself --> admin
    lan -- your network, if you allow it --> admin
    lan -- Cloudflare Tunnel --> admin[Admin page<br/>port 9001]
    app([Your app with an API key]) --> api[API for messages<br/>port 9000]
    admin -. starts, stops, sets up .-> api
```

- **Local network** is a switch of its own, off by default. It's apart from
  [Who can connect](security.md#who-can-connect), so the admin page can be open on your Wi-Fi while the API is
  on **Tunnel only**, and the other way round. Even if the API is open to **Anywhere**, the admin page isn't.
- **It never answers over mobile data.** A VPN such as [Tailscale](security.md#who-can-connect) counts as the
  local network.
- **Without HTTPS, the key crosses your network unencrypted.** Use that only on a network you trust, or turn on
  [HTTPS](#https) for the admin page.

## HTTPS

The admin page has its own switch for HTTPS and its own choice of a certificate, both under **Connect → Admin page**.

1. Under **Certificate**, choose one:
   - **Same as the server** uses the one under **Connect → Server**, and changes along with it.
   - **Self-signed**, **Paste certificate and key** and **PKCS#12 file** give the admin page one of its own. They work
     [as for the server](https.md).
2. Under **Ports and HTTPS**, tap **Edit** and turn on **Serve HTTPS**.

The local network then gets the admin page over HTTPS only, at port `9444`. Plain HTTP stays on the phone, for its own
browser and the tunnel.

- **Until you change it, the switch goes along with the server:** if you turn on HTTPS there, the admin page has it too,
  with the same certificate.
- **With a new certificate**, a browser warns again if it doesn't know it, and `lds` asks you to compare the fingerprint.
  The app shows it under **Connect → Admin page → Certificate**.
- **It stays on this phone.** A [backup](settings.md#backup-and-restore) has the certificate of the server, but not one that is
  only for the admin page.

## Admin keys and API keys

Admin keys work like [API keys](security.md#api-keys): each has a name, is shown once, and is stored only as a
hash. You can switch one off, or revoke it, and whoever uses it is signed out at once. But they are two kinds:

- An API key never works on the admin page, and an admin key never works on the API for messages.
- An admin key has either **full access**, which is everything on the admin page, or is **read-only**. You choose that when
  you create it. To change it later, revoke the key and make a new one.
- **Only somebody at the phone can create, switch off or revoke them.** They aren't part of a
  [backup](settings.md#backup-and-restore), and restoring one leaves them alone.

## A key that can only read

For a program that only watches the phone, such as a dashboard or an uptime check, tap **New admin key** and choose
**Read-only**. You can have several, each with its own name. This needs version 1.10.0 or newer.

- It sees what the admin page shows: how the gateway is doing, the statistics, the settings, the names and limits of the API
  keys, the webhooks and the tunnel's log. The status has the phone numbers of the SIM cards, if Android knows them.
- **It can't change anything**, also not start or stop the server. So it can't create an API key either, and **never gets to
  your texts**.
- Of a webhook's address it only sees the host, such as `https://hooks.example.com/…`, and no values of headers. Many services
  put a secret there.
- It works on the admin page, with `lds`, in LDS Companion and with the [API](admin-api.md). A change is refused with a message.

For example, this asks how the phone is doing:

```sh
curl -H "Authorization: Bearer sga-7k3m-..." https://phone-admin.example.com/api/v1/status
```

To watch it from outside your network, [lead the tunnel to the admin page](#from-anywhere). If Cloudflare Access is in front, the
program also has to send its service token, in the headers `CF-Access-Client-Id` and `CF-Access-Client-Secret`.

## Stopped, but still there

**Stop** ends the server for messages: the API stops answering, and new texts aren't forwarded to webhooks. The
admin page stays open, so you can start it again from where you are. The tunnel stays connected too.

- The notification stays and says so. The phone stays awake for it, which needs a little battery.
- After a restart of the phone, the admin page only comes back if **Start on boot** is on. The server then
  starts as well.
- **To end everything**, turn off **Admin page** and tap **Stop** in the app.

## From anywhere

You need the [Cloudflare Tunnel](tunnel.md). The one that leads to the API can lead to the admin page too, with a second
hostname. You don't need another tunnel or token. **Connect → Admin page → From the internet** in the app has these
steps as well.

```mermaid
flowchart LR
    you([You, or lds]) -- phone-admin.example.com --> access{Cloudflare Access}
    app([Your app]) -- sms.example.com --> tunnel
    access -- knows you --> tunnel[The same tunnel]
    access -- a stranger --> stop[Stops here]
    tunnel -- localhost:9001 --> admin[Admin page]
    tunnel -- localhost:9000 --> api[API for messages]
```

### Protect it with Cloudflare Access

Do this first. Without it, anyone on the internet can open the login page. Nobody can guess the key, but it's better if
strangers don't even get that far, for example if one day the app has a security hole. Cloudflare Access checks who
somebody is before a request reaches the phone. It's free for small teams.

1. In the [Cloudflare dashboard](https://dash.cloudflare.com/), open **Zero Trust → Access controls →
   Applications**, and add a self-hosted application for a new hostname, for example `phone-admin.example.com`.
2. **For your browser:** add a policy with the action **Allow** that includes your own email address.
3. **For [`lds`](#from-the-command-line) and other programs:** under **Access controls → Service credentials → Service Tokens**, create a
   service token. Then add a second policy to the same application, with the action **Service Auth**, that includes
   this token.

Cloudflare then sends you a code by email before it shows the page, which asks for the key as before.

### Lead the tunnel to it

1. Under **Networking → Tunnels**, open the same tunnel. Under **Routes**, choose **Add route → Published application**, and
   enter the hostname from above.
2. Set the service URL to `http://localhost:9001`. It stays plain HTTP, also with HTTPS on: Cloudflare encrypts the
   way to the phone.
3. In the app, open **Connect → Admin page → From the internet**. As soon as the tunnel is connected, the app finds the hostname by
   itself, opens it like a stranger would, and tells you whether Cloudflare stops them. **Check if it's protected** does that again.

**Local network** can stay off for that. If Access isn't there, the admin page in the browser reminds you too.

## What it can't do

- **Change itself**: its keys, port, or who can open it. That's only on the phone. An admin key still reaches further than
  this page: see [what else it opens](#what-else-an-admin-key-opens).
- **Cut the connection you're using.** Connected through the tunnel, you can't switch it off or change its token.
- **Set up HTTPS**, become the default SMS app, or grant permissions. That's on the phone.
- **Read secrets.** You can enter a new tunnel token, but not see the one that is there.
- **Download or restore a backup**, because a backup has secrets in it. **Back up now** saves one to the folder you
  chose on the phone.
- **Show messages.** With an admin key, [LDS Companion](companion.md#manage-a-phone) can delete a text from the gateway, but it needs an
  API key to show it.
- **Update the app without help on Android 11 or older**, or before the app may install apps. Somebody then has
  to do it on the phone.

### What else an admin key opens

Besides creating API keys and webhooks, an admin key with full access can:

- **Replace the token of the Cloudflare Tunnel.** Whoever owns the new tunnel decides where it leads. That can be the
  API, the admin page, or other devices on the phone's local network.
- **Open the server to Anywhere.** Then everything that can reach the phone can try to connect, and only the API key
  protects it. See [Who can connect](security.md#who-can-connect).

The phone shows a notification when somebody does either of these with an admin key, adds an API key or a webhook
with it, gives an API key permissions that key didn't have, or raises its [sending limits](security.md#sending-limits). It names the admin key. On Android 13 and newer, this
needs the permission for notifications.

## If it doesn't work

| What you see | What to do |
| --- | --- |
| The page doesn't open | Is **Admin page** on, and does the app show its notification? From another device, **Local network** has to be on |
| It opens with `https://` only, or not at all with `http://` | [HTTPS](#https) is on. Use the `https://` address in the app |
| The browser warns about the certificate | It's one that the phone made itself. Compare the fingerprint with the one in the app, or use [your own certificate](https.md#your-own-certificate-pem) |
| It doesn't open on the same Wi-Fi | Guest networks often keep devices apart. Use another network, or the tunnel |
| "This key is wrong" | Did you enter an API key (`sgw_…`)? You need an admin key (`sga-…`) |
| "This admin key is read-only" | Sign in with a key that has full access. The app says which ones are read-only |
| Nothing after a restart of the phone | Turn on **Start on boot** under **Settings** |

**Did a key get into the wrong hands?** Revoke it on the phone. Revoking an admin key doesn't undo what somebody did
with it, so check these too:

- **Connect → API keys** and **Connect → Webhooks**, for anything you didn't add.
- **Connect → Cloudflare Tunnel**. If the token may not be yours, enter your own again, or turn the tunnel off.
- **Connect → Server**. **Who can connect** should be what you chose, not **Anywhere**.

## From the command line

[`lds`](https://github.com/LazyDroidSMS/lds-cli) does the same as the page, for one or several phones. It uses the same
address and an admin key. If Cloudflare Access is in front, it also asks for the client ID and the secret of a
[service token](#protect-it-with-cloudflare-access). It's still in development.

To manage the gateway from your own programs, see the [Admin API](admin-api.md).
