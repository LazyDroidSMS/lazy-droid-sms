# Admin API

What the [admin page](admin.md) uses, for your own programs. It answers at the address of the admin page, below
`/api/v1/`. To send and read messages, use the [other API](api.md), which has its own port and keys.

```sh
curl -H "Authorization: Bearer sga-7k3m-..." http://192.168.1.50:9001/api/v1/status
```

- **Every request needs an admin key**, as `Authorization: Bearer <key>`. Without one, the answer is `401`.
- **For a program that only watches the phone, use a [read-only key](admin.md#a-key-that-can-only-read).** It works for each `GET`.
  Everything else is refused with `403`. `connection.readOnly` in the status says whether a request came with one.
  Such keys need version 1.10.0 or newer, which has `read-only-keys` in its `features`.
- Requests and answers are JSON. Times are in milliseconds since 1970, by the phone's clock.
- An error has a status from 400 on, and `{"error": "What went wrong."}`, written for people. `409` means that the
  request is fine, but the phone can't do it right now.
- **A request with a mistake changes nothing**, also if only one of its fields is wrong.
- Within `v1`, answers only get new fields. Ignore the ones you don't know.

| Request | What it does |
| --- | --- |
| [`GET status`](#status) | Everything about how the gateway is doing |
| `POST start`, `POST stop` | Starts or stops the server. The admin port stays open. Answers with the status once it's done |
| [`GET settings`, `PATCH settings`](#settings) | Reads the settings, or changes the ones you send |
| [`GET keys`, `POST keys`](#api-keys) | Lists the API keys, or creates one |
| `PATCH keys/{id}`, `DELETE keys/{id}` | Changes an API key, or revokes it with the webhooks it registered |
| `POST keys/{id}/regenerate` | Gives it a new value. The old one stops working at once |
| [`GET webhooks`, `POST webhooks`](#webhooks) | Lists all webhooks, or adds one |
| `PATCH webhooks/{id}`, `DELETE webhooks/{id}` | Switches a webhook on or off, or deletes it |
| `DELETE messages/{id}` | Deletes a text from the gateway for good, see [Messages](#messages). `409` while it's still being sent |
| [`GET stats`](#statistics) | The [statistics](settings.md#statistics) |
| `GET tunnel/log` | The last lines of the tunnel's log, as `{"lines": […]}` |
| `POST backup` | Saves a backup to the folder that was chosen on the phone. `409` if there is none |
| `POST update/check` | Looks for a newer version |
| `POST update/install` | Makes a backup, downloads the newer version and installs it. `409` if somebody has to do it on the phone |

`backup` and both `update` requests answer `202` with the status, and go on for a while. Ask for the status to see how
far they are.

## Status

```json
{
  "time": 1798544543541,
  "version": "1.10.0",
  "features": ["settings", "keys", "webhooks", "stats", "tunnel-log", "update", "backup", "delete-messages", "tunnel-routes", "send-limits", "read-only-keys"],
  "connection": { "cloudflare": false, "access": false, "key": "my-laptop", "readOnly": false },
  "server": {
    "state": "running",
    "problem": null,
    "port": 9000,
    "httpsPort": null,
    "addresses": [{ "from": "local", "url": "http://192.168.1.50:9000" }]
  },
  "phone": { "model": "Pixel 6a", "android": "17", "batteryPercent": 100, "charging": true, "batteryCelsius": 25.0 },
  "sims": [{ "subscriptionId": 1, "slot": 0, "displayName": "SIM 1", "carrierName": "Carrier", "number": null, "isDefaultSms": true }],
  "tunnel": { "state": "off", "problem": null, "connections": 0, "apiHostname": null, "adminHostname": null },
  "today": { "received": 5, "sent": 2, "failed": 0, "onTheWay": 0, "bySim": [{ "slot": 0, "received": 5, "sent": 2 }] },
  "usage": {
    "cpuPercent": 0.5, "memoryBytes": 95200000, "phoneMemoryBytes": 5900000000, "phoneFreeMemoryBytes": 2500000000,
    "diskBytes": 51700000, "phoneDiskBytes": 118000000000, "phoneFreeDiskBytes": 60000000000
  },
  "apiKeys": 1,
  "webhooks": 1,
  "listeners": 0,
  "backup": { "folder": true, "folderName": "Backups", "running": false, "lastAt": null, "lastFile": null, "problem": null },
  "update": { "activity": "idle", "percent": null, "available": null, "notesUrl": null, "alone": true, "checkedAt": null, "problem": null },
  "problems": []
}
```

- **`features`** says what this version can do. If a name that you need is missing, the app on the phone is too old for it.
- `server.state` is `running`, `stopped` or `failed`, with the reason in `problem`. An address is `from` the
  `internet` or the `local` network.
- `tunnel.state` is `off`, `connecting`, `connected` or `problem`. `apiHostname` and `adminHostname` are the public hostnames that lead
  to the API and to the admin page, as Cloudflare has told the tunnel.
- `usage` is what the app itself needs. `cpuPercent` compares with an earlier request, so it's `null` in the first one.
- `listeners` is how many apps follow the [event stream](events.md).
- `update.activity` is `idle`, `checking`, `downloading` or `installing`. `alone` says whether an update needs nobody at the phone.
- Each entry of `problems` has an `id` that stays the same, such as `permissions`, `battery`, `certificate`, `tunnel-only`,
  `no-keys`, `keys-to-review`, `server` or `backup`, and a `message` for people.

## Settings

Send only what you want to change:

```sh
curl -X PATCH http://192.168.1.50:9001/api/v1/settings \
  -H "Authorization: Bearer sga-7k3m-..." -d '{"retentionDays": 14, "startOnBoot": true}'
```

The answer has all settings, after the change.

| Field | Values |
| --- | --- |
| `startOnBoot` | `true` or `false` |
| `port` | The HTTP port of the server, 1024 to 65535. The server restarts |
| `listenMode` | [Who can connect](security.md#who-can-connect): `tunnel`, `local` or `anywhere`. The server restarts. `tunnel` needs a tunnel that is on |
| `eventStream` | `true` or `false` |
| `webhooksPhoneOnly` | `true` if API keys can't change webhooks |
| `webhookRetrySeconds`, `webhookRetryHours` | 10 to 99999, and 1 to 720 |
| `retentionDays` | How long messages are kept. 0 keeps them forever |
| `tunnel` | `true` or `false` |
| `tunnelToken` | Write only: the token, or the whole command from Cloudflare. `null` removes it. `hasTunnelToken` says whether there is one |
| `autoUpdate`, `updateFrequency`, `updateWifiOnly` | The frequency is `daily`, `weekly` or `monthly` |
| `backup`, `backupFrequency`, `backupKeep` | Backups by themselves, how often, and how many to keep |
| `httpsEnabled`, `httpsPort` | Read only. Set up [HTTPS](https.md) on the phone |
| `tunnelHostname` | Read only: the public hostname of the API, which the phone learns from Cloudflare. The same as `tunnel.apiHostname` of the status |
| `allowTailscale`, `httpOnLan` | Read only, and always `true` and `false`. They were settings up to version 1.7.0, and only stay for older programs |

A change that would cut the connection you're using is refused with `409`: the tunnel, if you come through it. The admin port's own settings aren't here at all, see
[What it can't do](admin.md#what-it-cant-do).

## API keys

```json
{
  "id": "4d55859c-d068-44bc-9672-8b0bc33dec34",
  "name": "billing-app",
  "prefix": "sgw_d90411c4",
  "scopes": ["send", "read"],
  "enabled": true,
  "needsReview": false,
  "createdAt": 1798544543642,
  "lastUsedAt": null,
  "countries": ["PH"],
  "maxParts": 6,
  "ratePerMinute": 10,
  "ratePerDay": 200,
  "key": null
}
```

- `POST keys` needs a `name`, and takes `scopes`, see [Scopes](api.md#scopes). Without them, the key can send and read.
- **`key` is only there in the answer to `POST keys` and `regenerate`.** Nobody can read it again after that.
- `PATCH keys/{id}` takes `enabled`, `scopes` and the limits. The new scopes replace the old ones.
- **`countries`, `maxParts`, `ratePerMinute` and `ratePerDay` are the [sending limits](security.md#sending-limits)**, if `features`
  has `send-limits`. `countries` is a list of two-letter codes, or `null` for all. For the others, `0` is no limit.
- `POST keys` takes the limits too. **Without them, a new key gets the usual ones.** For a key without limits, send
  `"countries": null, "maxParts": 0, "ratePerMinute": 0, "ratePerDay": 0`.
- `needsReview` marks a key [from before permissions existed](security.md#keys-from-before-permissions-existed). Sending its
  `scopes` clears it.

## Webhooks

`POST webhooks` takes the same fields as [the other API](api.md#post-apiv1webhooks): `url`, and if you like `events`, `secret`,
`headers` and `insecure`. The `secret` is only in that answer.

This API sees and changes all webhooks, not only its own. `createdVia` says where one came from: `phone`, `api`, `admin`, or
`unknown` if it's older than that. `createdBy` is the name of the key. `PATCH webhooks/{id}` takes `enabled`.

With a read-only key, `url` ends after the host, as in `https://hooks.example.com/…`, and the value of each header is `********`,
because both can have a secret in them.

## Messages

This API can delete a text, but not show any. The `id` is the one from [the other API](api.md#the-message-object). It's gone from the
gateway's list, from the API and from the events that are kept for the [event stream](events.md), whose clients get a `resync`.
[Some copies stay](settings.md#deleting-texts).

## Statistics

`GET stats?range=week`, with `day`, `week` or `month`. Without a range, it's `day`.

- `received`, `sent`, `delivered`, `failed`, `onTheWay` and `parts` are the totals. `parts` is how many SMS were sent, which is what
  carriers count.
- `columns` has one entry per hour or day, oldest first, by the phone's clock. Each has the texts and what the app
  needed on average. `cpuPercent`, `memoryBytes` and `diskBytes` are `null` while nothing was measured.
- `byKey`, `bySim` and `failures` say who sent, through which SIM, and why texts failed.
- Texts are counted from the messages on the phone, so nothing is older than `retentionDays`.
