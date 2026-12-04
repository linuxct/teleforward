# TeleForward

Send the Android notifications you care about to a Telegram chat.

> **Vibe-coded project notice**
> This app was built entirely with AI assistance (Claude) from scratch — it is not a manually maintained codebase.

There's no server. The app *is* the bot: it keeps your bot token on the phone and talks to the
Telegram Bot API directly. Nothing to host and no TeleForward account. Optional link reconstruction
uses YouTube or Apple’s iTunes Search API.

```
┌─────────────────────────────────────────────┐
│ WhatsApp · Messages                         │
│ Alice                                       │
│ Are you free tonight?                       │
│ 21:04                                       │
├─────────────────────────────────────────────┤
│ [ 💬 Reply ][ ✅ Mark read ][ 🗑 Dismiss ] │
└─────────────────────────────────────────────┘
```

Those buttons act on your phone, from Telegram.

## Setup

1. Message [@BotFather](https://t.me/BotFather), send `/newbot`, copy the token it gives you.
2. Install TeleForward, read the disclosure, and decide whether to allow notification access.
3. Paste the token. Open the bot in your own private Telegram chat, press **Start**, then tap
   **Capture chat** in the app.
4. Open **Apps** and switch on what you want forwarded.

A bot can't message you until you've pressed Start at least once. If the first send fails, that's
usually why.

## What it does

**Picks what forwards.** Per app, per notification channel, or per individual chat. A chat rule beats
its channel, which beats the whole app. Channels and chats only appear in the list once you've
received something from them, because Android won't let one app enumerate another's.

**Acts on your phone from Telegram.** Every forward carries the buttons that notification actually
offers — reply, mark read, delete, media controls, whatever the app exposes — plus Dismiss. Reply
sends a real message from your phone. You can also just reply to the forwarded message.

**Rebuilds the real link** ✨. Android won't let the app read a notification's tap action, so
TeleForward reconstructs the link from what it *can* see and appends it:

| App | You get |
|---|---|
| YouTube | the video (live streams and premieres are exact) |
| Apple Music | the song |
| WhatsApp | the chat |

It's best-effort. If it can't be sure, it adds nothing rather than sending you to the wrong place.

**Media.** Music notifications forward with cover art and transport controls, and the chat keeps only
the current track — each new song replaces the last one and gets pinned so you can find it. Skipping
through an album gives you one message, not twelve.

**Also:** images, optional notification avatars, Wi-Fi-only delivery, a global pause, and a
delivery log. Spanish and English.

## Buttons: when they work

This is the one thing worth understanding, because it's a real constraint rather than a bug.

Telegram gives a bot a few seconds to respond to a button press. With no server, the app has to be
*listening at that moment* — it can't be woken up on demand. So:

- **Screen on** → the app checks for Telegram actions.
- **Just after a forward** → the app checks in the background for a few minutes, with a handful of
  later catch-up checks. Android may defer these checks.

You'll rarely meet a dead button anyway: when you dismiss a notification on the phone, its buttons
disappear from the chat straight away. That part needs nothing listening.

## Good to know

- Actions only work while the notification is still on your phone.
- **Reply** is only silent where the app supports inline reply (WhatsApp, Telegram X). Others open the
  app on your phone — those buttons are marked `↗`.
- **WhatsApp groups can't be linked.** WhatsApp Web has no URL that opens a group, so group messages
  forward without a link. The old-style group id starts with the *creator's* phone number, so linking
  it would open the wrong chat.
- Contact photos are off by default. Telegram renders every image at full bubble width, so a 64px
  avatar becomes a blurry slab.
- One recipient only.
- Doze and OEM battery managers can delay things. Excluding the app from battery optimisation helps.

## Privacy

TeleForward is for forwarding notifications from your own device. Use a private Telegram chat
you control. Telegram bot chats are not end-to-end encrypted Secret Chats.

The bot token is encrypted on-device with Android Keystore. Clear sent entries from the delivery
log or use Android Settings → Apps → TeleForward → Storage → Clear storage to erase all local
app data. Delete copies already sent in Telegram separately.

[Privacy Policy](https://linuxct.github.io/teleforward/privacy/)

## Build

```bash
echo "sdk.dir=/path/to/Android/Sdk" > local.properties

./gradlew :app:assembleDebug      # → app/build/outputs/apk/debug/
./gradlew :app:testDebugUnitTest  # unit tests, no device needed
```

Android 8+ (Material You needs 12+). Kotlin, Compose, Hilt, Room, WorkManager, Retrofit, Coil.

## Google Play release

1. Enable GitHub Pages from the default branch’s `/docs` directory. Open
   `https://linuxct.github.io/teleforward/privacy/` in a signed-out browser and use it in Play
   Console only once it is publicly reachable. The listing must identify the same app or publisher
   as the policy.
2. Configure Play App Signing. Add `PLAY_UPLOAD_KEYSTORE_BASE64`, `PLAY_UPLOAD_STORE_PASSWORD`,
   `PLAY_UPLOAD_KEY_ALIAS`, and `PLAY_UPLOAD_KEY_PASSWORD` as GitHub Actions secrets. Run **Play
   bundle**, then download and upload `app-release.aab` from the `teleforward-play` artifact. For a
   local signed bundle, configure the Play upload key in the ignored `keystore.properties` and run
   `./gradlew :app:bundleRelease`. Do not upload the GitHub APK or reuse signing keys
   unintentionally. For an existing Play listing, use its registered upload key and a version
   code higher than any already uploaded. Existing sideload installations can update in place
   only if their signing certificate matches the Play distribution certificate.
3. Complete **App access**, **Data safety**, **Content rating**, **Target audience**, **Ads**,
   and any other declarations Play Console requests. For Data safety, account for notification
   and message content, images, Telegram chat/account identifiers, and any personal information
   in forwarded content; also account for YouTube and Apple link lookups, and distinguish
   device-only storage from transfers off the device. Do not select “no data collected or
   shared” just because there is no developer-operated server. Apply any exemptions only if the
   actual behavior qualifies under the [Data safety guidance](https://support.google.com/googleplay/android-developer/answer/10787469).
4. Give reviewers reproducible steps to grant notification access, pair a disposable dedicated
   Telegram bot/chat, select a source app, generate a test notification, and verify delivery.
   Never share a production bot token. Use synthetic notifications for store screenshots and
   testing.
5. Test the bundle on an internal track before production. If Google requires closed testing
   for your developer account, finish it and apply for production access first. Google makes
   the review decision; notification access and background transfers are central to review.

## Nothing is forwarding?

In order:

1. Notification access still granted? Some OEMs revoke it after a force-stop.
2. Global pause off?
3. App **and** channel enabled? Remember a chat rule overrides its channel.
4. Did you press Start in the bot?

**Settings → Send test message** checks the Telegram half on its own, and the **Delivery log** shows
what happened to each item.
