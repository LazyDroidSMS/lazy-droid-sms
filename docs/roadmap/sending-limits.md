# Plan: sending limits per API key

**Status:** done. See [Sending limits](../security.md#sending-limits) in the user guide.

## Decided

- **New keys start with modest limits**: the countries of the SIMs, 6 SMS parts per text, 10 texts a minute and 200 in 24 hours. That
  also goes for keys made through the admin API without naming any. Existing keys stay as they were, without limits.
- **Countries are stored as two-letter codes** (`PH,US`), not as dialing prefixes, because `+1` is shared by the USA and
  Caribbean countries that are popular for fraud. The library libphonenumber tells them apart. Android has it too, but
  doesn't let apps ask it which country a number belongs to.
- **When the country isn't clear, the text isn't sent.** A number without `+` counts as one from the SIM's country only if it's
  valid there.
- **The count per minute is only in memory. The one per day comes from the saved messages**, so it survives a restart.
- Raising a limit through the admin port shows a notification on the phone, like more permissions do.
