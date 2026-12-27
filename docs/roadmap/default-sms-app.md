# Plan: optional default SMS app mode

**Status:** not started. The first step is a prototype.

An optional mode where SMS Gateway is the phone's default SMS app, so that a gateway phone on
Android 17 gets every one-time code right away.

- Off by default. The user turns it on, and Android asks them to confirm.
- Not needed on Android 16 and older, where the gateway keeps working as it does today.
- The catch: a phone has only one default SMS app, so the gateway replaces Google Messages or Samsung
  Messages in that role. That suits a spare phone, not one used for everyday texting.

## The problem

Android 17 holds back texts with one-time codes from most apps for 3 hours, to stop apps from
stealing them. What the gateway gets depends on the kind of code and on the app's `targetSdk`:

| Text | Android 16, target 36 | Android 17, target 36 | Android 17, target 37 |
| --- | --- | --- | --- |
| Normal text | arrives | arrives | arrives |
| Ordinary code: `Your verification code is 482913` | arrives | arrives | **held back** |
| Code tied to a website (WebOTP), with a last line like `@example.com #771204` | arrives | **held back** | not tested |

This is why `targetSdk` stays at 36 for now. That keeps ordinary codes working, but doesn't help with
the ones tied to a website: Android 17 holds those back whatever the app targets.

According to Google, the default SMS app is exempt.

### How sure this is

- The table comes from emulator tests in December 2026, with one text of each kind and a wait of 10 to
  20 seconds. The 3 hours are from Google's documentation. Nobody has checked that the texts really
  arrive after that.
- The exemption for the default SMS app is **not tested**. The prototype has to prove it.

Google's documentation:
[apps targeting Android 17](https://developer.android.com/about/versions/17/behavior-changes-17),
[all apps on Android 17](https://developer.android.com/about/versions/17/behavior-changes-all).

## Steps

1. **Prototype**, on its own branch: the least that makes Android 17 accept the gateway as the default
   SMS app. Send it both kinds of code. If they don't arrive right away, the idea doesn't work: stop
   there.
2. **The real thing:**
   - save every text to the phone's own message store
   - show notifications for new texts
   - receive MMS, so that picture and group messages aren't lost
   - a basic screen to write a text, which Android requires of a default SMS app
   - the setting, with an explanation of what the user gives up, including RCS chats
   - the user guide

`sms/SmsReceiver.kt` listens to `SMS_RECEIVED`. The default SMS app also gets `SMS_DELIVER` for the
same text, so make sure that no text is stored or sent to webhooks twice.

## Later: targeting Android 17

This mode would remove the one-time-code problem only for people who turn it on. For everyone else,
`targetSdk` 37 would still hold back ordinary codes.

From 37, both apps also need the `ACCESS_LOCAL_NETWORK` runtime permission to talk to other devices on
the local network. See
[Local network permission](https://developer.android.com/privacy-and-security/local-network-permission).

## Testing on emulators

- `adb emu sms send <number> <text>` fakes an incoming text. `\n` in the text makes a line break, which
  a WebOTP code needs.
- On Android 16 and 17, `adb emu redir` arrives on the emulated mobile network, where the gateway
  answers `403` on purpose. Use `adb forward` instead, or the `wlan0` address from inside the emulator.
- On Android 9, `uiautomator dump` fails while a text cursor blinks. If an older dump file is still
  there, you read the previous screen.
