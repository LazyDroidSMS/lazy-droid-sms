# Plan: sending limits per API key

**Status:** not started. The database columns and backup fields already exist in `ApiKeyEntity` and
`GatewayBackupCodec`, so no database migration is needed when this is built.

Right now, any API key with the `send` scope can send as many messages as it likes, of any length, to
any non-short-code number — including expensive international numbers. Android's own SMS throttle
(30 messages per minute by default in AOSP before prompting on screen) is the only brake. If a `send`
key leaks, it can run up carrier charges before anyone notices.

## What is already reserved

`ApiKeyEntity` (`app/src/main/java/io/github/jpbaking/smsgateway/data/Entities.kt`) and
`GatewayBackupCodec` already store and back up four fields per key (currently unused):

| Field | Meaning |
| --- | --- |
| `countries` | Allowed country calling codes or ISO regions, or `null` for any destination the gateway allows |
| `maxParts` | Maximum SMS segments per message (`0` for no limit) |
| `ratePerMinute` | Maximum outgoing messages per minute (`0` for no limit) |
| `ratePerDay` | Maximum outgoing messages per day (`0` for no limit) |

## Still to do

1. **Enforcement in `GatewayServer` (`POST /api/v1/messages`):**
   - Check destination country against `countries`, segment count against `maxParts` (using Android's
     `SmsManager.divideMessage`), and per-key rolling counts against `ratePerMinute` and `ratePerDay`.
   - Return clear errors (`403` for disallowed country or excessive parts, `429` with `Retry-After`
     for rate/daily limits) before handing anything to `SmsSender`.
2. **Phone UI (`ApiKeysSection`):**
   - Let the user view and edit sending limits when creating or editing a key with `send`.
3. **Admin API, admin page, and clients:**
   - Expose limit fields on `/api/v1/keys` (and advertise a new capability in `ADMIN_FEATURES` so
     older gateways fail cleanly).
   - Add controls to the admin web page (`app/src/main/assets/admin/`),
     [LDS Companion](https://github.com/LazyDroidSMS/lds-companion), and
     [lds-cli](https://github.com/LazyDroidSMS/lds-cli).
4. **Docs and tests:**
   - Update `docs/api.md`, `docs/admin-api.md`, and `docs/security.md`.
   - Unit tests covering country matching, multipart segment counting, per-minute/per-day windows,
     backup/restore round-trip, and existing keys migrating with unlimited (`0` / `null`) defaults.

## Open decisions

- **Defaults for newly created keys:** start unlimited (`0` / `null`) so nothing surprises scripts, or
  suggest conservative defaults (for example, same country as the SIM and a modest per-minute/day cap)
  in the creation dialog?
- **Country format:** store ISO 3166-1 alpha-2 codes (`US,PH,DE`) vs. dialing prefixes (`+1,+63,+49`),
  and how to handle national-format numbers when the phone can't resolve a country code.
- **Rate window storage:** in-memory sliding window for `ratePerMinute` vs. querying Room `messages`
  table (so `ratePerDay` survives app/service restarts).
