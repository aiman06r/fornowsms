<p align="center">
  <img src="docs/pictures/banner.webp" width="100%" alt="Taar. SMS, sorted on your phone. Beside it two phones that show the messages page of the app, in light and in dark colours.">
</p>

<h1 align="center">Taar</h1>

<p align="center"><b>The SMS inbox that tidies itself. Free, open source, no ads.</b><br>
For Android 8 and newer. Now in closed testing.</p>

<p align="center">
  <a href="https://groups.google.com/g/apps-beta-testing-dhananjaytech"><img src="docs/pictures/button-join.webp" width="290" alt="Step 1: join the test group"></a>
  <a href="https://play.google.com/apps/testing/com.dhananjaytech.messages"><img src="docs/pictures/button-install.webp" width="290" alt="Step 2: install from Google Play"></a>
</p>

<p align="center">
  <img src="docs/pictures/home.webp" width="24%" alt="Messages page: a one-time code with a copy button on top, then a parcel and a bill, then the sorted messages of today.">
  <img src="docs/pictures/reminders.webp" width="24%" alt="Reminders page: two parcels, two bills with their due dates and a train, in the order of their days.">
  <img src="docs/pictures/money.webp" width="24%" alt="Money page: the sum of the bills to pay, and the payments and income found in bank messages.">
  <img src="docs/pictures/home-dark.webp" width="24%" alt="The messages page in dark colours.">
</p>

Banks, shops, parcels, bills, offers: many SMS are not from people. Taar puts each one in its place and shows you the part that matters. All of this happens on your phone.

[What it does](#what-it-does) · [Privacy](#privacy) · [Join the test](#join-the-test) · [Questions](#questions) · [Build it](#build-it-yourself) · [Licence](#licence)

## What it does

### 🗂️ Sorts your messages

<img src="docs/pictures/tabs.webp" width="100%" alt="All tabs: All, Personal, Transactions, OTP, Bills, Travel, Orders, Health, Food, Services, Offers and Spam.">

Personal, transactions, codes, bills, travel, orders, health, food and offers each get their own tab. Is a message in the wrong tab? Move it, and Taar can remember where such messages from that sender belong. You can also make your own tabs and rules.

### 🔑 Puts codes in front

<img src="docs/pictures/codes.webp" width="100%" alt="A one-time code on the messages page, in large digits, with the amount, the shop, the time left and a copy button.">

A one-time code stands on top in large digits, with a copy button. Taar also shows the shop and the amount when the SMS names them. Old codes can be deleted automatically.

### ⏰ Reminds you of bills and trips

<img src="docs/pictures/bills.webp" width="100%" alt="Two bills in Reminders with the amount, the due date and the button Mark as paid.">

Taar finds bills, parcels, tickets and appointments in your SMS and lists them by day. You can open the SMS that a reminder came from, and ignore a reminder that is wrong.

### 💰 Shows your money in one place

Payments, income, bills to pay, and the balances that your bank sends by SMS. You can hide the amounts or lock the page.

### 🛡️ Warns you about scams

<img src="docs/pictures/scam.webp" width="100%" alt="Likely a scam: a personal number, not a company sender ID. The link does not belong to the sender. A short link hides where it goes. It scares you to act today. Buttons: Block and Report.">

Taar marks messages that look like fraud, tells you which signs it found and warns you before you open their links. No filter finds every scam, so stay careful with links and codes.

### 💬 And it is a complete SMS app

- Two SIMs, picture messages, group messages and scheduled messages
- Search, pinned chats, stars, archive, and a recycle bin
- App lock with your fingerprint or screen lock, also for single chats
- Light, dark and black, colours, fonts, chat wallpapers and swipe actions
- Backup to a file on your phone, with a password if you want one
- Reads XML backups of the app "SMS Backup & Restore"

**Ten languages:** English, हिन्दी, मराठी, ગુજરાતી, தமிழ், తెలుగు, বাংলা, ಕನ್ನಡ, മലയാളം, ਪੰਜਾਬੀ

## Privacy

- 📱 **On your phone:** sorting, reminders, balances and scam warnings all work there, and so does the AI model.
- 🙅 **Nothing for us:** no account, no advertising network, no tracking. We do not receive your messages. The app has a link to our other app, SpendSense, on Google Play; the two exchange no data.
- 📴 **No internet permission:** the test version on Google Play cannot go online by itself.
- 💾 **Backups are your choice:** a file in a folder that you choose, with a password if you want one.

The source code also has an optional, encrypted backup to your own Google Drive. It is not in the test version, and a version with it needs the internet permission. All details: [privacy policy](PRIVACY.md).

## Join the test

Google Play shows the app only to testers for now. This is how you join:

1. **[Join the test group](https://groups.google.com/g/apps-beta-testing-dhananjaytech)** with the Google account that you use on your phone.
2. **[Open the test page](https://play.google.com/apps/testing/com.dhananjaytech.messages)** with the same account and become a tester.
3. Tap the link to Google Play on that page and install Taar.
4. Open Taar and make it your default SMS app. The SMS on your phone show there by themselves.

Does the test page say that the app is not available? Then check that you joined the group with the same account, and try again a little later.

**Found a mistake?** [Open an issue](https://github.com/DhananjayBhosale/taar/issues). Please use invented examples, never your real messages, numbers or codes.

## Questions

<details>
<summary><b>Why must Taar be my default SMS app?</b></summary><br>

Taar needs this role to receive, save, send and delete messages. You can change back at any time in Android's settings.
</details>

<details>
<summary><b>What happens to my messages when I remove Taar?</b></summary><br>

Your sent and received SMS stay in Android's own message store, where your next SMS app finds them. Drafts, scheduled messages, settings, own tabs and own reminders go away with Taar. Make a backup first if you want to keep your settings, tabs and reminders.
</details>

<details>
<summary><b>I come from Microsoft SMS Organizer. What moves?</b></summary><br>

The SMS you sent and received show in Taar by themselves. Stars, own folders and own reminders do not move. Are some messages only in SMS Organizer's Google Drive backup? Restore them there first, because only SMS Organizer can open that backup.
</details>

<details>
<summary><b>Does it support RCS chats?</b></summary><br>

No, Taar supports SMS and MMS. If you use RCS in Google Messages, turn it off there first, or some replies may not reach Taar.
</details>

<details>
<summary><b>Does it read bank messages from every bank?</b></summary><br>

Taar knows many Indian banks and shops, but not all of them, and a message can land in the wrong tab. You can correct it. Taar uses your SMS and the amounts that you enter or correct. It does not connect to your bank, so it cannot show a full account statement.
</details>

<details>
<summary><b>Is there a version for iPhone?</b></summary><br>

No. Taar is an Android app.
</details>

## How it works

1. An SMS arrives and is saved in Android's message store.
2. Rules written in Kotlin look for codes, amounts, dates, senders and links. A small AI model helps with the sorting.
3. Taar puts the message in a tab, and makes a card or a reminder from it when it finds something to do.

| Folder | What is in it |
|---|---|
| `app` | The app itself: start, navigation, updates |
| `core/intel` | The rules that read a message |
| `core/ai`, `ml/v10` | The AI model and the code that runs it |
| `core/telephony` | Receiving, sending, notifications, SIMs |
| `core/data`, `core/backup` | The database, search, backup and restore |
| `feature/*` | The pages: inbox, chat, reminders and money, look, settings, first start |

## Build it yourself

You need JDK 21 or newer to start Gradle, and the Android SDK 37.1. Gradle downloads the JDKs it uses itself.

```sh
./gradlew :app:assembleDebug
./gradlew :core:intel:test :core:ai:testDebugUnitTest
```

<details>
<summary><b>Build switches</b></summary><br>

- `-Pmessages.model=off` builds the app without the AI model.
- `-Pmessages.google=off` builds the app without Google's two libraries: no backup to Google Drive and no word about a new version on Google Play. With both switches off, the app holds free software only.
- The backup to Google Drive needs your own Google Cloud client: put `drive.clientId=…` in `local.properties`. Without it the app does not offer that backup and has no internet permission.
</details>

Some comments point to working notes and scripts that are not in this repository. The example messages, people and personal numbers in the tests and pictures are invented. Some company names and public service numbers are real.

## Licence

The code is under the [GNU General Public License 3.0](LICENSE), with this additional permission under its section 7: you may combine the app with Google Play services libraries, with Google's Play in-app update library and with the AI model in this repository, and pass on the result. The terms of the GPL apply to everything else in it.

Google Play services (`play-services-auth`, only for the sign-in of the optional Google Drive backup) and the Play in-app update library (`app-update`, only to offer a newer version from Google Play) are not free software.

The AI model in `ml/v10/pack` and `ml/v10/pack-test` is not under the GPL. It is a changed version of Gemma 3 270M, and Google's Gemma Terms of Use apply to it: see `Notice`, `Modifications.txt` and `Gemma-Terms.html` in those folders. Gemma is provided under and subject to the Gemma Terms of Use found at gemma.ai/resources/terms.

Fonts and the symbols of the settings have their own licences: see `core/design/src/main/res/raw`. The category pictures come from Dhananjay Tech's own app SpendSense and are under the GPL here.
