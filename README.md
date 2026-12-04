# Ledger

[![CI](https://github.com/moontasir-me/money-manager/actions/workflows/ci.yml/badge.svg)](https://github.com/moontasir-me/money-manager/actions/workflows/ci.yml)

Ledger is an offline money manager for Android. It reads bKash, EBL, DBBL/Rocket and mobile-operator SMS on the phone and turns them into a ledger, account balances, loan and DPS reminders and monthly statistics. It uses a Nothing OS–style design: readable tabular amounts, dot-matrix accents, monochrome controls and a restrained red accent.

<p>
  <img src="docs/home.png" width="200" alt="Home: widget stack and account tiles">
  <img src="docs/stats.png" width="200" alt="Month widget">
  <img src="docs/widget.png" width="200" alt="Dark theme: next-due widget">
  <img src="docs/statement.png" width="200" alt="Settings">
</p>

## Features

- **Automatic SMS tracking:**
  - debits, credits, fees, balances and TrxIDs from bKash, EBL, DBBL/Rocket and operators
  - Bangla Teletalk call charges
  - past messages can be imported from the inbox
- **Accurate timing:** entries use the transaction time written in the SMS (bKash, EBL, DBBL), and the time the phone received it is kept too. SMS that arrive late or out of order don't make an older balance look newer.
- **Auto-sync:** the recent inbox is re-checked when the app opens and twice a day, so SMS missed by the live receiver (for example, blocked by a battery saver) are still recorded.
- **OTP-safe:** OTP and verification messages are dropped before anything is stored.
- **Balances:** latest reported or manually set balance plus subsequent ledger movements, with snapshot anchoring to avoid double counting. Phone balance supports USSD and estimated top-ups. Each account has a configurable low-balance alert; 0 disables it.
- **Loans and DPS:**
  - loan notices and repayments are tracked automatically; a loan closes once repaid
  - DPS plans are built from bKash payments and the provider's own SMS (e.g. IDLC): weekly or monthly, amount saved, next dates, and maturity
  - reminders 3 days before, 1 day before, on the due day and when overdue
  - a red alert on Home for anything due within 3 days
- **Own-account transfers:** money moved between bKash, EBL and DBBL is marked Self Transfer and isn't counted as spending or income.
- **Self-repair:** after an update, an import or a statement upload, stored entries are re-read with the current rules. Categories you set yourself are kept.
- **Home-screen widget:** next loan and DPS dates in dot-matrix; follows light/dark mode.
- **Categories:** automatic categorisation, plus "always use this category for …" rules you set.
- **Statistics:**
  - 12-month in/out chart, year totals and amount saved
  - 90-day balance trend
  - breakdowns by category and by account
- **Statement check:**
  - upload a bKash, EBL or DBBL statement as a PDF (password-protected supported) or CSV; the bank is detected from the header
  - rows are matched by TrxID first, then by amount and date; results are saved per month, so a six-month bKash statement fills every month
  - transactions the app never saw (bKash often sends no SMS) are added automatically; a row that looks like an entry already in the app (same side, within a day, similar amount) is held for review. Reference matches validate principal and fee, and disagreements between SMS and statements show an explicit choice of values
  - the Insights card shows each account's latest statement month, so last month's statement reads OK early in the new month
  - a reminder on the 3rd of every month to upload last month's statements
- **Monthly summary:** when a month ends, a notification sums it up; tap it, the This month widget or the Stats spending card to open the month with a dot-matrix pie of spending by category, money in, saved, per-day average, DPS, loans, fees, biggest expense and spending by account.
- **Backup and export:** password-encrypted full local backup/restore, plus CSV export. Backups include rules, reminders, DPS, deleted-entry tombstones, statement reviews and settings.

## Privacy

Everything stays on the device:

- The app has **no `INTERNET` permission**, so it cannot send data anywhere.
- Automatic Android cloud backup and device transfer are disabled (`allowBackup="false"`). You control encrypted local backups through Settings → Data.
- Statement PDFs are read with Android's built-in PDF reader. No third-party PDF code is bundled.

## Install

1. Download `Ledger.apk`, or build it yourself (see [Build](#build)).
2. Install it.
   - **Over USB:** run `adb install -r Ledger.apk`.
   - **Copying the APK to the phone:** if Play Protect warns about an unknown app, choose **Install anyway**.
3. Open Ledger and tap **Allow SMS**. If Android says *"Restricted setting"*, go to **App info → ⋮ → Allow restricted settings** and try again.

Requires Android 8.0 or newer. Reading PDF statements needs Android 15 or newer; on older versions, use CSV.

## Build

Requirements: JDK 17 and the Android SDK (platform 35).

```bash
./gradlew :app:testDebugUnitTest   # unit tests
./gradlew :app:lintRelease         # Android lint
./gradlew :app:assembleRelease     # app/build/outputs/apk/release/app-release.apk
./gradlew :app:connectedDebugAndroidTest   # Room migration and persistence checks (needs an emulator)
```

### Signing

Release builds are signed with a key outside the repository. Put `keystore.properties` in the project root:

```properties
storeFile=keystore/release.jks
storePassword=…
keyAlias=ledger
keyPassword=…
```

Without it, the release build is debug-signed (this is what CI does). **Keep the keystore backed up.** Android only installs an update over the existing app when the signing key matches.

## Architecture

Single-activity Jetpack Compose app with a manual dependency container.

```
SMS ─▶ SmsReceiver ─▶ LedgerRepository ─▶ SmsParser ─▶ Room (txns, balances, dues, …)
                            │                                 │
                            └─▶ DuesRepository ─▶ Notifier    ├─▶ MainVm ─▶ Compose UI
Statement file ─▶ StatementRepository ─▶ StatementParser      └─▶ DuesWidget
                                       └─▶ Reconciler
```

- **Parsing is pure Kotlin** (`sms/`, `statement/`) with no Android dependencies, so it is unit-tested on the JVM.
- **Money** is stored as `Long` paisa, so there are no floating-point rounding errors.
- **Database migrations** are explicit and keep existing data.

### Project structure

```
app/src/main/java/app/dotledger/
├── LedgerApp.kt, MainActivity.kt
├── data/        Room entities, DAO, database, repositories, preferences
├── model/       Account, Direction, categories
├── sms/         SMS parser, categoriser, receiver, USSD
├── statement/   Statement parser and reconciler
├── notify/      Notifications and the reminder worker
├── widget/      Home-screen widget (rendered as a dot-matrix bitmap)
└── ui/          Screens, sheets, components, dot-matrix font and icons, theme
```

## Adding or fixing an SMS format

1. In the app, go to **Setup → Unread SMS → Copy all** to collect messages that weren't understood. OTPs are never stored.
2. Add each message, with personal numbers masked, as a test in `app/src/test/.../SmsParserTest.kt`.
3. Adjust `SmsParser.kt` or `Categorizer.kt` until the tests pass.
4. In the app, tap **Retry** in Unread SMS, or import again. Imports never create duplicates.

If a sender name is different on your phone, change it in **Setup → Senders**.

## Limits

- PDF statements need Android 15 or newer; scanned (image-only) PDFs need a CSV with named columns.
- Nothing's NDot/NType82 fonts are used only if the phone exposes them; they are never bundled.
- Android has no Finance app category, so the APK declares Productivity. Nothing's Smart Drawer decides its own grouping.

See [CHANGELOG.md](CHANGELOG.md) for what changed in each version.

## Tech

Kotlin 2.0 · Jetpack Compose (Material 3) · Room · WorkManager · Coroutines/Flow · AGP 8.7 · Gradle version catalog
