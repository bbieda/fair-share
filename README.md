# FairShare

FairShare is an Android app for sharing expenses with friends. You create a group, add the people in it, write down
who paid for what, and the app works out who owes whom and the fewest transfers needed to settle up. Groups live on
a small server, so everyone in a group sees the same expenses and balances, and the app keeps working offline.

The app's interface is in Polish. The detailed design notes in `docs/` are in Polish as well.

## Features

- **Groups** - create a group, add people by name (they do not need an account yet) and invite them with an
  8-character group code. A person who joins with the code takes over the expenses of the name they pick.
- **Expenses** - split equally, by exact amounts, or by receipt items ("who had what"). Expenses have a category and
  a date. Can't decide who pays? A spin wheel picks the payer at random.
- **Receipt scanner** - take a photo of a receipt (or pick one from the gallery) and the app reads the shop, the
  items and the total. Several receipts in one photo are detected and can be added as one expense or separately.
- **Settling up** - debts in each group are simplified, so with three or more people there are fewer transfers.
  "Rozlicz się" shows only your own transfers, together with the other person's bank account or BLIK phone number.
  A repayment counts only after the other person confirms it.
- **Dashboard (Pulpit)** - your overall balance, what you owe and what you are owed, your balance with each person
  across all groups, and repayments waiting for your confirmation.
- **Statistics** - spending per month and per category, for your share or for everything, per group or overall,
  with a monthly budget and a notification when you go over it.
- **Weekly AI summary** - once a week a model writes a short summary of your spending with a few tips.
- **Activity** - a feed of changes in your groups, with unread badges and optional notifications.
- **Profile** - name, profile photo (visible to people in your groups), payment details, display currency (NBP
  exchange rates), password change and account deletion.
- **Offline first** - every change is saved on the phone first and sent to the server when the network is back.

## How it works

```
phone (Room: local copy + queue of changes)  --HTTPS/JSON-->  server/api/api.php  -->  MySQL / MariaDB
                                                                     |
                                                                     +-->  Google Gemini (scanner, item names, summaries)
```

- **App** - Kotlin, Jetpack Compose with Material 3, Navigation Compose, ViewModels and a Room (SQLite) database.
  Amounts are stored as whole grosze (`Long`), never as floating point numbers.
- **Sync** - every row has a `uid` (UUID) shared by the server and all phones. Changes go into a local queue
  (`pending_ops`) and are pushed one by one; each operation is idempotent. The phone pulls newer rows using a
  version counter kept by the server. Sync runs when the app opens, after each change, every 15 seconds while the app
  is on screen, and roughly every 15 minutes in the background.
- **Server** - a single PHP file (`server/api/api.php`) with a MySQL or MariaDB database. The phone never talks to the
  database directly, and no secrets (database password, Gemini key) are in the repository or the APK.
- **Receipt scanner** - ML Kit reads the text on the phone, without the internet, and rule-based parsing extracts
  the items and the total. Only when the items do not add up to the total is the photo sent (through the server) to
  a Gemini model.

## Project structure

```
app/                         Android app
  src/main/java/com/fairshare/
    data/                    repository, settings, exchange rates, budget notifications
      ai/                    item name cleanup and weekly summaries
      db/                    Room entities, DAOs and the database
      model/                 money, debt simplification, item split, invite codes, payment methods
      sync/                  server API client, sync manager, background sync job
    scanner/                 receipt OCR, rule-based parser, Gemini reader, multi-receipt splitter
    ui/
      navigation/            app scaffold, bottom bar and navigation graph
      screens/               one file per screen
      components/            shared UI pieces
      viewmodel/             ViewModels
  src/test/                  unit tests
  schemas/                   Room schema of every database version
server/
  api/api.php                the whole server API
  schema.sql                 database tables
  migrations/                schema changes for running servers
  fairshare-config.example.php
  test/                      end-to-end server test (Docker + Python)
scripts/                     Windows helper scripts (run on a phone or emulator, check the AI models)
docs/                        design notes (in Polish)
```

## Requirements

- Android Studio (it brings the Android SDK and a JDK)
- JDK 17 or 21 to run Gradle. Gradle 8.10 does not run on JDK 25, so if your default Java is newer, point
  `JAVA_HOME` to an older JDK.
- An Android 8.0 (API 26) or newer phone or emulator

## Building and running

1. Clone the repository and open the folder in Android Studio.
2. The server address comes from `fairshare.apiUrl` in `gradle.properties`, which points to the shared production
   server. To use your own test server, set the same key in `local.properties`; it takes priority.
3. Pick a device and press **Run**.

From the command line:

```
gradlew assembleDebug          build the debug APK
gradlew installDebug           build and install on a connected device
gradlew test                   run the unit tests
```

On Windows there are also helper scripts:

| Script | What it does |
|---|---|
| `scripts\uruchom-na-telefonie.bat` | builds the app, installs it on a phone connected by USB and starts it |
| `scripts\uruchom-na-emulatorze.bat` | starts an emulator, installs the app and copies a few receipt photos to its gallery |
| `scripts\zapisz-log.bat` | after a test, saves the app's log, new scans and the debug database from the phone |
| `scripts\sprawdz-gemini.bat` | checks every AI model the app uses, through the server |

To test shared groups on one computer, run the app on a phone and on an emulator (or on two emulators with
`powershell -File scripts\uruchom-na-emulatorze.ps1 -Second`) and log in with a different account on each.

## Server

The server is one PHP file and a MySQL or MariaDB database, so it runs on ordinary shared hosting.

1. Create the tables: load `server/schema.sql` into an empty database.
2. Copy `server/fairshare-config.example.php` to `fairshare-config.php` two folders above `api.php` (outside the
   web folder), fill in the database details and optionally a Google AI Studio key, and make it readable only by
   your account (`chmod 600`). Without a key the scanner uses ML Kit and the rules only, and there are no AI
   summaries.
3. Upload `server/api/api.php` to the web folder.
4. Check it: `api.php?action=ping` should return `{"ok":true,"service":"fairshare","tables":13}`.

When updating a running server, apply new files from `server/migrations/` before uploading the new `api.php`.
Step-by-step deployment for the hosts we use is in `docs/chmura.md`.

### Server test

`server/test/scenario.py` walks through a two-person scenario on an empty database: accounts, groups, joining with a
code, offline expenses, settlements confirmed and rejected, photos and more. It runs against PHP and MySQL in
Docker; the commands are in `docs/chmura.md`. Run it after every change to `api.php` or `schema.sql`.

## Security

- Passwords are stored with bcrypt. Login tokens are 256 random bits and the server keeps only their SHA-256 hash.
  Unused tokens expire after 180 days.
- Failed logins, new accounts and AI requests are rate limited.
- Every change is checked against group membership, and the phone only downloads the groups it belongs to.
- The app uses HTTPS only and its data is excluded from Android backups.
- Only product names, shop names and spending totals are sent to AI models. Names of people, e-mail addresses and
  payment details are not.

## Limitations

- There is no password reset, because the server does not send e-mails.
- There are no push notifications. With the app closed, changes made by others arrive with the next background sync.
- A person can be removed from a group (or leave it) only when their balance in that group is zero. Groups cannot
  be deleted, only archived.

## Documentation

| File | Topic |
|---|---|
| `docs/chmura.md` | server, deployment, sync, security |
| `docs/baza-danych.md` | local database tables and balances |
| `docs/skaner.md` | receipt scanner |
| `docs/pozycje.md` | splitting an expense by receipt items |
| `docs/ai.md` | AI models, limits and privacy |
