# Plan: admin port, command line client, and several phones

**Status:** step 1 is done, see [Admin page](../admin.md) and [Admin API](../admin-api.md). The other steps aren't
started. Their order is a suggestion.

Manage a gateway phone from elsewhere, and manage several of them from one place. The model is
[LazyDroidHost](https://github.com/LazyDroidHost/lazy-droid-hosting), which has an admin port, an API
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
- **Admin keys have no permissions to choose from.** Each can do everything.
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
- LazyDroidHost uses port 8089 for its admin page, so this one is on 8088. Both apps can run on one phone.

## Steps

1. ✅ **Admin port, keys, API and page:** status, settings, API keys, webhooks, logs, backup and updates. With a
   reference in the user guide.
2. **Command line client**, in a repository of its own from the start. No release before the admin API
   has settled.
3. **Several phones in LDS Companion.** The phone that is saved today becomes the first one. Always show
   which phone is active, so that nobody replies from the wrong number.
4. **Admin functions in LDS Companion.**
5. **Move LDS Companion to its own repository**, once the API is stable:
   - Installed apps look for updates in this repository. One last release from here has to point them to
     the new one. Whoever skips it has to install by hand.
   - The signing key has to be the same, or Android refuses the update.
   - It shares the `:backup` and `:updater` modules with the gateway. Decide between a library and a copy.

The status of the admin API has the gateway's `version` and `features`, so that clients in other repositories
can say "update this phone first".

## Open questions

- What to call a saved phone, and how to switch. Suggestion: just "phone", for example
  `use attic` and `--phone attic`. Use the same words as `ldh`.
- The name of the command line client.
