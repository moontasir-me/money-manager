# Ledger

[![CI](https://github.com/moontasir-me/money-manager/actions/workflows/ci.yml/badge.svg)](https://github.com/moontasir-me/money-manager/actions/workflows/ci.yml)

An Android money manager for bKash, EBL, DBBL/Rocket and mobile airtime. Ledger turns transaction SMS and bank statements into account balances, spending reports and payment reminders. All processing happens on the device.

Developed by **Tanim**.

<p>
  <img src="docs/home.png" width="200" alt="Account balances">
  <img src="docs/stats.png" width="200" alt="Monthly insights">
  <img src="docs/widget.png" width="200" alt="Month widget">
</p>

## Features

- SMS imports with transaction references, fees and reported balances.
- PDF and CSV statements with full descriptions in transaction details.
- Custom categories, notes, categorisation rules and own-account transfers.
- Monthly reports, account trends and configurable low-balance alerts.
- Loan and DPS tracking and repayment reminders.
- Three resizable home-screen widgets: balance, dues and month.
- Encrypted local backup/restore and CSV export.
- Light and dark themes with dot-matrix accents and Nothing Red.

## Install

Requires **Android 8.0+**. PDF statements require **Android 15+**; use CSV on older devices.

Install a signed APK from [Releases](https://github.com/moontasir-me/money-manager/releases), or [build from source](#build). Development APKs are attached to successful [CI runs](https://github.com/moontasir-me/money-manager/actions/workflows/ci.yml) as `Ledger-development-apk`. Android may ask you to allow installation from the app opening the APK.

For updates, install over the existing app with the **same signing key**. Do not uninstall if you want to keep your data.

## Get started

1. Open Ledger and grant SMS access to enable transaction tracking.
2. In **Settings → Import & sync**, import existing messages. Use the refresh icon to check recent SMS again.
3. Check **Settings → Account balances** and **Low balance**. Set an alert limit to `0` to disable it.
4. Tap a transaction to view its source and statement description, choose a category or add a note.
5. In **Insights**, upload a statement for the account and period you want to check.

Allow notifications for payment and low-balance alerts. Phone permissions are used for optional USSD balance checks. If Android blocks a requested permission, check **App info → Allow restricted settings**; availability depends on the device.

### Statement imports and re-imports

| Action | Result |
| --- | --- |
| First upload for a new account/month | Matches existing entries and adds clear missing rows. Look-alikes and conflicts wait for review. A reconciled closing balance can become the account's balance anchor. |
| Re-upload an imported month | Refreshes descriptions and review results. Existing transaction IDs, categories, notes, amounts, fees, dates, original SMS and balances stay unchanged. No transactions are added automatically. |
| **Add valid rows** or **+** | Adds the selected missing entries after your review. This can change balances. |
| **Use statement values** | Replaces the conflicting entry's financial values after your review. Categories and notes are kept. |

Reference IDs are matched first. Without a reference, matching uses the amount, date, fee and available post-transaction balance. Ambiguous matches stay in review. Re-importing a month does not restore deleted transactions. If a file includes both previously imported and new months, the new months follow the first-upload rules.

Full descriptions appear when you tap a transaction. Re-upload older statements once to recover text that earlier versions truncated. Matching SMS keep their original message; statement descriptions are linked separately. Re-import protection persists after restarting the app and restoring a backup.

EBL and bKash PDFs must have selectable text and readable table columns. Password-protected PDFs are supported. Image-only PDFs need conversion to a CSV with named columns. Incomplete extraction stops with an error rather than importing a partial table.

Example CSV; amounts are in taka, and fees are separate from the principal:

```csv
date,description,trxId,debit,credit,fee,balance
2026-11-01,Salary,EXAMPLEIN01,,1000.00,0.00,1000.00
2026-11-02,Groceries,EXAMPLEOUT01,100.00,,0.00,900.00
```

Leave `trxId` blank when the source has no transaction reference. Review the detected account, dates and amounts before accepting financial changes.

### Backup and restore

Use **Settings → Data → Backup** for a complete, password-encrypted `.ledger` backup. Keep the password separately; it cannot be recovered.

**Restore replaces the current ledger and settings.** Export a backup first if you need to keep the current data. Version 1.18 accepts backups from database schemas 6 and 7; its backups require version 1.18 or newer. CSV export is a report, not a full backup.

## Privacy and permissions

- No `INTERNET` permission, account login or server connection.
- SMS and statements are processed locally. OTP and verification messages are filtered before storage.
- Android cloud backup and automatic device transfer are disabled. You control local backups.
- PDF text extraction uses Android's platform reader.

## Build

Requirements: **JDK 17**, Android SDK **platform 35**, and the SDK path configured through Android Studio, `ANDROID_HOME` or `local.properties`.

```bash
git clone https://github.com/moontasir-me/money-manager.git
cd money-manager
./gradlew :app:assembleDebug
```

Install the debug build on a connected device:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Debug, CI and published release builds can use different signing keys. Only builds signed with the same key can update each other.

### Release signing

Create your own Android signing keystore and an untracked `keystore.properties` in the project root:

```properties
storeFile=keystore/release.jks
storePassword=YOUR_STORE_PASSWORD
keyAlias=ledger
keyPassword=YOUR_KEY_PASSWORD
```

```bash
./gradlew :app:assembleRelease
# app/build/outputs/apk/release/app-release.apk
```

Without `keystore.properties`, release builds use the debug key for development and CI. Back up your release key securely; future updates must use the same key. Never commit signing credentials.

## Test

```bash
./gradlew :app:testDebugUnitTest :app:lintRelease
# With an Android 15+ emulator connected:
./gradlew :app:connectedDebugAndroidTest
```

The Android suite checks database migrations, accounting, statement re-imports, encrypted restore, notification cancellation and review controls. It erases its test app's data: run it on a disposable emulator, not your everyday phone. GitHub Actions runs unit tests, lint, release assembly and emulator checks.

## Development

Kotlin · Jetpack Compose · Room · WorkManager · Coroutines/Flow

- `data/`: database, migrations, accounting, imports and backups.
- `sms/` and `statement/`: parsers, categorisation and reconciliation.
- `ui/`: screens, theme and dot-matrix components.
- `notify/` and `widget/`: alerts and the home-screen widgets.

Sources are under `app/src/main/java/app/dotledger/`. Money is stored as integer paisa. Database migrations preserve existing records.

To support another SMS format, add a masked regression fixture under `app/src/test/`, update the parser, then run the tests. Report parsing issues with the app version, sender and a redacted sample. Do not share account numbers, OTPs, personal statements or backup passwords.

## Device limitations

Installed Nothing fonts are used only when exposed by the phone; font binaries are not bundled. Nothing Smart Drawer controls app grouping. The APK declares Android's supported Productivity category because there is no public Finance category.

See the [changelog](CHANGELOG.md) for release history.
