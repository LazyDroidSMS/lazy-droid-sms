# Plan: what's left of the default SMS app mode

**Status:** the mode itself is built. See the user guide: [Default SMS app](../default-sms-app.md).

## What the prototype showed

Tested on an Android 17 (37.2) emulator in December 2026, with `targetSdk` 36 and one text of each kind:

| Text | Any other app | Default SMS app |
| --- | --- | --- |
| Normal text | arrives | arrives |
| Ordinary code: `Your verification code is 482913` | arrives | arrives |
| Code tied to a website (WebOTP), with a last line like `@example.com #771204` | **held back** | arrives in the same second |

The mode was then tested on a real phone with a SIM, except for MMS: the carrier doesn't offer it.

Still not checked: whether held-back texts really arrive after 3 hours, which is what Google's
documentation says.

Google's documentation:
[apps targeting Android 17](https://developer.android.com/about/versions/17/behavior-changes-17),
[all apps on Android 17](https://developer.android.com/about/versions/17/behavior-changes-all).

## Still to do

- **Test MMS on a real mobile network.** So far it has only been received on an emulator, from a fake
  server.
- **Send pictures and group messages.** Replying to a group is switched off until then.
- Maybe later: MMS in the API and webhooks.

## Later: targeting Android 17

`targetSdk` stays at 36. From 37, Android 17 holds back ordinary codes too, for everyone who doesn't turn
this mode on.

From 37, both apps also need the `ACCESS_LOCAL_NETWORK` runtime permission to talk to other devices on
the local network. See
[Local network permission](https://developer.android.com/privacy-and-security/local-network-permission).

## Testing on emulators

- `adb emu sms send <number> <text>` fakes an incoming text. `\n` in the text makes a line break, which
  a WebOTP code needs.
- `adb emu sms pdu` does nothing on emulator 37.3. To fake an MMS announcement, call the phone service's
  `injectSmsPduForSubscriber` as root, with a class 1 message.
- MMS is switched off on the emulator. `cmd phone cc set-value -s 0 enabledMMS true` turns it on, and the
  mobile profile (APN) needs the type `mms`.
- `Telephony.Sms.getDefaultSmsPackage` doesn't name the app on Android 17, even when it has the role. Ask
  `RoleManager.isRoleHeld` instead.
- On Android 16 and 17, `adb emu redir` arrives on the emulated mobile network, where the gateway
  answers `403` on purpose. Use `adb forward` instead, or the `wlan0` address from inside the emulator.
- On Android 9, `uiautomator dump` fails while a text cursor blinks. If an older dump file is still
  there, you read the previous screen.
