# Changelog

## 2.1.1
- Smaller, even dots: the calendar, Recent, payments and widgets share one normal size. Only unusually high days and amounts are one step larger.

## 2.1
- Three home-screen widgets in the dot style: Balance (2×2), Dues (4×2) and Month (4×4). Each can be resized and follows light and dark mode.
- Dues shows every payment as a dot and lists more payments as it gets taller. A Dues widget already on the home screen keeps its place.
- Widgets update after a new SMS and when you leave the app.

## 2.0.1
- A line under the payment dots says what they mean: "6 weeks paid · week 7 next" for a DPS, "1 of 3 paid" for a loan.

## 2.0
- Home, Insights and the Add screen are redrawn as dots that move from one shape to the next.
- The top card has five pages made of the same dots: balance, month, a spending calendar, days until the next payment, and phone balance. Dots move away from the finger.
- Accounts are circles and squares whose rim fills towards the low-balance limit. Tapping one opens its last 30 days, with buttons for its entries and the phone balance check.
- Loans and DPS show one dot per payment; tapping turns them into the days left, and the date opens the details. Completed loans and DPS plans no longer appear on Home.
- Blinks mark a low balance, a payment due within three days and today. An account lights up when its SMS arrives while Ledger is open or in the background.
- Insights shows spending per day and per category in one card. Drag across it to read a day or a category.
- The Add button is in the middle of the menu, available on every tab, and grows into the entry screen.
- Animations are skipped when the phone is set to remove them.

## 1.21
- "Tk … will be deducted … as Loan instalment on …" sets the loan's due date. It was recorded as a payment, which lowered the bKash balance and the loan. Other "will be debited/charged" notices no longer count as payments either.
- An SMS that reaches the phone late is recorded once. The live receiver filed it by sent time and the inbox check by arrival time.
- DPS plans keep their own weekday when an installment is paid a day late or early, and IDLC's "DPS has been opened" SMS starts the plan.
- Loans and DPS update only from SMS and statements: their Paid, Stop, Save and edit controls are gone, and DPS plans stopped earlier are tracked again. Your own reminders keep their buttons.
- A matured DPS is listed under "Finished DPS" on Home with what was saved and paid out.
- Loan repayments go to the loan with that installment first.
- The first launch re-reads the last year of SMS and repairs false payments, duplicates, loans and DPS plans saved by older versions.

## 1.20
- DPS payments added from a bKash statement join the provider's plan. They were filed under a separate "DPS" plan, which split the payment history and showed a monthly date.
- DPS plans are weekly unless the provider says monthly or the payments are a calendar month apart.
- A wrong monthly date saved by an earlier version is replaced with the weekly one; a manual "Paid" still counts for one installment.
- With several running accounts at one provider, a payment goes to the one whose due date is nearest.

## 1.19
- DPS: a bKash "DPS Payment" moves the running plan to its next date straight away, even after an older account at the same provider matured and before the provider confirms the payment. A payment that could belong to either of two running accounts is still left unassigned.
- DPS maturity notices without an account number close the right plan when only one account can have matured.
- A paid or replaced DPS plan also clears the reminder already on screen.
- Missed SMS: the inbox is re-checked when it changes, when another SMS arrives and every 4 hours, always before a reminder is sent. Added entries are announced.
- Payment-like SMS that can't be read now raise a notification and a Home notice instead of only appearing in Settings.
- Overdue loan and DPS reminders say when no payment SMS was found.

## 1.18
- Re-imported months refresh full descriptions without automatically adding entries, changing existing categories or notes, or applying a new closing balance. Financial differences require review.
- Re-import protection survives app restarts and encrypted backup/restore. Schema 6 backups remain supported; schema 7 stores the protection flag.
- Matching prevents stale add actions from duplicating reference-free entries after a description changes. Deleted entries stay deleted during upload.
- Existing ledger records are preserved when new statement rows are added.
- README rewritten with setup, import rules, CSV format, backup compatibility, signing and test instructions.

## 1.17
- Statement uploads add the rows the app never saw straight away; only look-alikes of existing entries wait for review.
- The Insights statement card shows each account's latest statement month instead of only the selected month.
- DBBL: rows with ID-only lines (CRM deposits, terminal IDs) and "-1.00" reversals are no longer dropped, and the end-of-statement footer is no longer glued to the last row.
- The statement result sheet opens at full height instead of staying at the "Reading…" size.
- CI runs the Room migration suite on a Pixel 6 emulator with the standard emulator action.

## 1.16
- EBL and bKash PDFs are read by their table columns, so wrapped descriptions, fees, booking dates and bKash times stay with the right entry. An incomplete extraction stops with an error instead of importing part of a statement.
- Tapping an entry shows its full statement description; SMS entries gain the linked statement details without losing their notes or locked category.
- Review actions report what was added or already recorded. Matching checks references across the account and uses balances to tell repeated amounts apart.
- Nothing Red `#D71921` in both themes; green for success, amber for warnings, red for failures and urgent states.

## 1.15
- Swipeable Balance, Month, Due and Phone cards with page dots.
- Dot-matrix bKash, EBL and DBBL marks; dot phone mark for airtime.
- Red, amber and green alert meanings, also used for notification tint.

## 1.14
- Dot-matrix headings, labels and figures; fewer labels on every screen.
- Refresh button on each main screen re-checks recent SMS.
- Uses the phone's installed NDot/NType82 fonts when the ROM exposes them, otherwise the app's own dot font. Nothing's font files are never bundled (their licence forbids redistribution).

## 1.13
- Visual refresh: balance card instruments, account cards, paired in/out totals and clearer navigation.

## 1.12
- A loan's posted reminder is cancelled as soon as its repayments close it; stale reminders from earlier versions are cleared on open.

## 1.11
- One balance projection: the latest snapshot plus later entries and fees. Current balances can be set in Settings.
- Statement closing balances apply at the end of the covered day; corrected uploads replace them.
- Statement rows matched by reference must agree on amount and fee; disagreements are shown for a choice. Missing rows are added only after confirmation.
- Fees on transfers, loans and DPS count as spending.
- Password-encrypted local backup and restore of the whole ledger and settings.
- Writes, edits and erase are coordinated so background sync can't race them.
- Separate DPS plans per provider account.
- Room schema 6 is exported; migrations from every earlier version are tested on an emulator in CI.

## 1.10
- Failed or pending payment SMS are no longer recorded.
- Exact, overflow-safe money parsing (Bengali digits included).
- Stricter sender matching; provider DPS notices only from the provider.
- Spreadsheet-safe CSV export.

## 1.9
- Dot-matrix ৳ icon, monthly summary notification and month screen with a dot pie, statement reminder on the 3rd.
