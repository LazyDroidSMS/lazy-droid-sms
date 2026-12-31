# Default SMS app

You can make LazyDroidSMS the phone's default SMS app. It's **off by default**, and most phones don't
need it.

- **Turn it on** if the gateway phone runs **Android 17** and has to get one-time codes right away.
- **Leave it off** on Android 16 and older, or on a phone you use for everyday texting.

## Why Android 17 needs it

Android 17 holds back some texts with one-time codes for 3 hours, so that other apps can't steal them.
The gateway then gets them late, and so do your webhooks and the API. Codes that are tied to a website
are affected, the ones with a last line like `@example.com #771204`. The phone's default SMS app is
exempt.

## What changes

| | Off | On |
| --- | --- | --- |
| One-time codes tied to a website, on Android 17 | 3 hours late | Right away |
| Where you read and write texts on the phone | Your messaging app | **LDS Messages**, a second icon that comes with the mode |
| Pictures and group messages (MMS) | Your messaging app | You can receive them, but not send them |
| RCS chats | Your messaging app | **Don't work** |
| The API, webhooks and event stream | | The same as before |

Texts you write in LDS Messages go out through the gateway. So they also show up in the API, the
webhooks and the [companion app](companion.md), without an API key name. MMS messages stay on the phone:
the API and webhooks only carry SMS.

## Turn it on

1. **Turn off RCS chats first**, in the messaging app you use now. Otherwise people who have RCS may
   keep sending you chats that never arrive.
2. In LazyDroidSMS, open **Settings → Default SMS app** and tap **Turn on**.
3. Allow the permissions if Android asks for them, and confirm that LazyDroidSMS becomes the default.

Your texts so far are kept: they are in the phone's own message store, which every messaging app shares.
With the role, Android also lets the app read your contacts, to show names. They aren't sent anywhere,
and the API doesn't offer them.

## LDS Messages

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="images/screens/lds-messages-dark.webp"><img src="images/screens/lds-messages-light.webp" alt="LDS Messages: the conversations of the phone." width="250" height="527" loading="lazy"></picture>
  <picture><source media="(prefers-color-scheme: dark)" srcset="images/screens/lds-messages-chat-dark.webp"><img src="images/screens/lds-messages-chat-light.webp" alt="A conversation in LDS Messages." width="250" height="527" loading="lazy"></picture>
</p>

It's laid out like the messaging app on Samsung Galaxy phones, and follows the phone's light or dark mode.

- **Conversations** and **Contacts** at the bottom, the pencil for a new message, and search at the top.
- **Touch and hold** a conversation to select it, then pin it to the top, mark it as read or delete it.
- **Touch and hold** a message to copy its text or code, share it or delete it.
- **Not sent?** The message gets a red mark. Tap it to try again.
- **Two SIMs?** Replies go out on the SIM the conversation last used. Tap the SIM in the message box to
  change it.
- **Links and other apps** can fill in the message box, but never send. If you already have a draft for that number, the app
  asks before replacing it.
- **Notifications** have **Reply**, **Mark as read** and, for a one-time code, **Copy code**.
- **MMS** download by themselves, but abroad they wait for a tap, because that can cost extra. This is
  new and hasn't been tested on a real mobile network yet. If one doesn't arrive, please open an
  [issue](https://github.com/LazyDroidSMS/lazy-droid-sms/issues).

**Deleting** a text here deletes it from the phone. The gateway's own list keeps its copy until it is
[cleaned up](settings.md#storage), unless you tick **Also delete it from the gateway**. For a conversation, that goes
for all texts from and to its number. A text that is still being sent stays in the gateway. See
[Deleting texts](settings.md#deleting-texts) for what that can't undo.

**Blocking** a number stops its texts before they reach any app, so the gateway, the API and your
webhooks don't get them either.

Pinned conversations and drafts aren't part of a [backup](settings.md#backup-and-restore), and neither
are the phone's own texts.

## Turn it off

Open **Settings → Default SMS app → Change SMS app**, and pick another app in Android's settings. Your
texts stay on the phone, and the gateway keeps running. If it was running, it stops for a moment.
