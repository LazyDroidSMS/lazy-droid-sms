# Plan: admin port, command line client, and several phones

**Status:** all five steps are done. See [Admin page](../admin.md), [Admin API](../admin-api.md) and
[Companion app](../companion.md).

Manage a gateway phone from elsewhere, and manage several of them from one place. The model is
[LazyDroidHost](https://github.com/LazyDroidHost/lazy-droid-host), which has an admin port, an API
for it, and a command line client called `ldh`.

## Decided

- **The admin API has its own port**, apart from the one for messages and webhooks. It's off by default.
- **It can be reached** from the phone itself, from the local network, and through the Cloudflare Tunnel
  with a hostname of its own.
- **Admin keys are managed apart from API keys.** They work like API keys: named, shown once, stored
  hashed, and they can be turned off and revoked. An API key never works on the admin port, and an admin
  key never works on the other one.
- **There will be a command line client** for the admin API.
- **The clients handle several phones**, with a way to switch between them. That goes for the command
  line client and for the companion app, LDS Companion.
- **LDS Companion gets admin functions too**, and stays a messaging app.
- **There is an admin page in the browser too**, as in LazyDroidHost.
- **Admin keys have no permissions to choose from.** Each can do everything. Later, [read-only keys](../admin.md#a-key-that-can-only-read)
  were added, for programs that only watch the phone.
- **Only somebody at the phone can create, switch off and revoke admin keys**, or change who can reach the admin port.
- **The admin port can be open to the local network while the gateway is on "Tunnel only"**, with a switch of its own
  that is off by default.

## What follows from that

- Admin is not a new `Scope`. Keys from before permissions existed have every scope (`Scope.ALL`), so
  they would become admin keys by accident.
- In LDS Companion, a phone has up to two connections: address and API key for the messages, and, only if
  wanted, address and admin key. Both can have their own Cloudflare Access service token.
- Whoever can create API keys can create one that reads every text. So an admin key is worth as much as
  the whole inbox, and the user guide has to say so.
- Secrets such as the tunnel token can be written through the API, but never read.
- LazyDroidHost uses port 8089 for its admin page, so this one is on 9001, or 8088 in older installations. Both apps can run on one phone.

## Steps

1. ✅ **Admin port, keys, API and page:** status, settings, API keys, webhooks, logs, backup and updates. With a
   reference in the user guide.
2. ✅ **Command line client**, called `lds`, in [a repository of its own](https://github.com/LazyDroidSMS/lds-cli).
   No release before the admin API has settled. Phones have names, and are switched with the same words as in `ldh`.
3. ✅ **Several phones in LDS Companion.** The phone that is saved today becomes the first one. Always show
   which phone is active, so that nobody replies from the wrong number.
4. ✅ **Admin functions in LDS Companion**, on the same four pages as in the browser. See
   [Companion app](../companion.md#manage-a-phone).
5. ✅ **Move LDS Companion to its own repository**, [lds-companion](https://github.com/LazyDroidSMS/lds-companion). It has
   copies of the shared modules, and the releases here bring its older versions along. See
   [Contributing](../../CONTRIBUTING.md#releases-maintainers).

The status of the admin API has the gateway's `version` and `features`, so that clients in other repositories
can say "update this phone first".
