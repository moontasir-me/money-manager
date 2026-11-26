# Ledger: offline money manager (Nothing OS style)

Ledger is a minimal money manager for Android. It reads your **bKash, EBL, DBBL (and Rocket)** and **mobile operator** SMS on the phone itself, records every debit and credit, keeps each account's latest balance, and tracks your phone balance. You can categorise income and spending and see monthly stats.

- **Fully offline.** The app does not request the INTERNET permission, so it can't send data anywhere.
- **OTPs are never stored.** It drops OTP and verification-code SMS before saving anything. Bank alerts that only *mention* OTP in a "never share" line are still read as transactions.
- Nothing OS design: true black / white, dot-matrix numerals, monospace labels, a single red accent, and a themed (monochrome) icon.

<p>
  <img src="docs/home.png" width="200" alt="Home">
  <img src="docs/stats.png" width="200" alt="Stats">
  <img src="docs/statement.png" width="200" alt="Statement check">
  <img src="docs/widget.png" width="200" alt="Dues widget">
</p>

## Install on your Nothing Phone (3a)

The APK is `Ledger.apk` in this folder. To rebuild it, run **Terminal → Run Build Task → Build release APK** in VS Code.

**Option A: USB, the simplest way (it also avoids the "restricted setting" block)**
1. On the phone, go to Settings → About phone and tap *Build number* 7 times. Then go to Settings → System → Developer options and turn on **USB debugging**.
2. Plug in the phone and run the VS Code task **Install on phone (USB)**, or run:
   ```bash
   /opt/homebrew/share/android-commandlinetools/platform-tools/adb install -r Ledger.apk
   ```

**Option B: copy the file**
1. Copy `Ledger.apk` to the phone (USB, Quick Share or Drive) and open it. Allow "install unknown apps" when the phone asks.
2. Open Ledger and tap **Allow SMS**. If Android says *"Restricted setting"*, go to Settings → Apps → Ledger → **⋮ (top right) → Allow restricted settings**. Then go back to Ledger and tap Allow again. Setup has an **App info** button that takes you there.

After the first grant, Ledger imports the last 90 days of SMS. You can import a longer range later from Setup.

## Screens

| Tab | What's there |
|---|---|
| **Home** | Total balance, this month's in/out, one card per account (bKash, EBL, DBBL, Phone, Cash), recent entries. Tap the Phone card to check your balance over USSD. |
| **Log** | Month-by-month list with account filters and search. Tap an entry to change its category, add a note, see the original SMS, or delete it. |
| **Stats** | Daily spending as a dot chart, spending and income by category, spending by account, and fees paid. |
| **Setup** | SMS access, inbox import, phone balance (SIM and USSD code), sender IDs, unrecognised SMS, theme, CSV export, and erase. |

The **+** button adds a manual entry, for example cash spending.

## How the numbers work

- Amounts are stored in paisa (integers), so there are no rounding errors.
- **Account balance** comes from the latest "Balance / Avl Bal" value in that account's SMS. For Cash, it is the sum of your manual entries.
- **Total balance** adds up bKash, EBL, DBBL and Cash. Phone balance is shown on its own card but isn't included in the total.
- **Not counted as income or spending:**
  - anything on the Phone account (otherwise a bKash recharge would be counted twice)
  - the categories `Self Transfer` and `Top-up`, which cover Add Money, bank↔bKash moves and Cash In
- **Fees** (for example the bKash cash-out fee) are added to the spending total.
- **"Always use this for X"** in the entry sheet saves a rule. Future SMS from that counterparty get that category, and past entries from it are re-categorised too.
- A deleted entry is hidden, not erased, so importing again never brings it back.

## Loans, DPS and reminders (v1.1)

- **bKash loan notice** ("You have received Loan of Tk X … first repayment of TK Y is due on D") creates a loan in **Upcoming** with the amount borrowed, the installment and the first due date. The "Digital Loan Tk X" credit is filed under `Loan`.
- **Loan Repayment** SMS are matched to an open loan. A payment that covers the remaining balance closes that loan; otherwise the oldest open loan is used. The amount left and the next due date update automatically.
- **DPS Payment** SMS create or update a monthly DPS. The next due date is one month after the payment.
- **Home → + Reminder** adds your own monthly reminder (rent, card bill, …). Tap any due to edit it, mark it paid or stop tracking it.
- **Notifications:** 3 days before, 1 day before, on the due day and once when overdue. You also get a confirmation when a loan or DPS SMS is recorded. They are checked twice a day and whenever an SMS arrives.
- Loans, repayments and DPS are **not counted as income or spending**. They are shown in Stats → *Loans & savings*.
- Teletalk per-call charges ("কাটা হয়েছে … বর্তমান ব্যালেন্স") keep your phone balance current. They're hidden from the main lists, appear under the Log → Phone filter, and are added up as *Phone usage*.

## Alerts, history and statements (v1.3)

- **Red alert bar** at the top of Home for anything due within 3 days.
- **Low balance:** an account card turns red below its limit. Defaults: bKash 500, Phone 20, EBL 5,000, DBBL 5,000. Change them in Setup → Low balance.
- **Stats history:**
  - 12-month in/out dot chart. Tap a month to open it.
  - Year totals and amount saved.
  - Total balance over the last 90 days.
- **Statements:** Stats → Statement → **+** to upload a PDF (password-protected is supported) or CSV.
  - The account is detected from the file. Each row is matched to recorded entries by amount, within ±3 days; bKash fees can be combined with the amount or listed as a separate row.
  - You see matched / missing / extra entries. Missing ones can be added with one tap.
  - The statement's closing balance is saved as that account's balance.
  - The reader works on the running-balance column, so it should handle most layouts. Send a masked real statement if one is misread.
- **10th of every month:** a notification asks you to upload last month's statements. Tapping it opens Stats.

## Tuning the SMS patterns

All parsing is in `app/src/main/java/app/dotledger/sms/SmsParser.kt` (amount, direction, fee, balance, TrxID, counterparty) and `Categorizer.kt` (default categories). Every format is covered by a test in `app/src/test/.../SmsParserTest.kt`.

When a message isn't understood:
1. Go to Setup → **Unrecognised SMS** → **Copy all**. Only messages from your tracked senders are kept there, and never OTPs.
2. Mask any account numbers and paste the messages to Claude. The patterns and tests get updated.
3. Rebuild, reinstall, and tap **Retry** in Unrecognised SMS (or import again).

If a sender name is different on your phone (for example your bank shows as "EBL ALERT" or "16216"), change it under Setup → **Senders**. No rebuild is needed.

## Updating the app

Each rebuild is signed with the key in `keystore/release.jks`, using the password in `keystore.properties`. Android only installs an update over the existing app when the signature matches. **Back up both files.** If you lose them, you have to uninstall, which deletes the app's data. Export a CSV first.

## Build requirements (already installed on this Mac)

- JDK 17: `/opt/homebrew/opt/openjdk@17`
- Android SDK: `/opt/homebrew/share/android-commandlinetools` (platform 35)
- Build stack: Gradle wrapper 8.11.1 · AGP 8.7.3 · Kotlin 2.0.21 · Jetpack Compose · Room
- Minimum Android version: 8.0. Target: Android 15.
