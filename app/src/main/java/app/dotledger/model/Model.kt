package app.dotledger.model

enum class Account(val label: String, val short: String) {
    BKASH("bKash", "B"),
    EBL("EBL", "E"),
    DBBL("DBBL", "D"),
    PHONE("Phone", "P"),
    CASH("Cash", "C");

    companion object {
        /** Accounts fed by SMS, in sender-matching priority order. */
        val smsAccounts = listOf(BKASH, EBL, DBBL, PHONE)
        fun of(name: String): Account = entries.firstOrNull { it.name == name } ?: CASH
    }
}

enum class Direction { IN, OUT }

object Categories {
    val expense = listOf(
        "Food", "Groceries", "Transport", "Shopping", "Bills", "Mobile", "Health",
        "Education", "Entertainment", "Rent", "Family", "Sent", "Cash", "Fees", "Call", "Other",
    )
    val income = listOf(
        "Salary", "Received", "Cashback", "Refund", "Interest", "Business", "Gift", "Other Income",
    )

    const val SELF_TRANSFER = "Self Transfer"
    const val TOP_UP = "Top-up"
    const val LOAN = "Loan"
    const val LOAN_REPAY = "Loan Repayment"
    const val DPS = "DPS"
    const val CALL = "Call"

    /**
     * Moves between your own wallets, borrowing and saving. Shown (and summarised in Stats),
     * but never counted as income or spending.
     */
    val neutral = listOf(SELF_TRANSFER, TOP_UP, LOAN, LOAN_REPAY, DPS)

    fun isNeutral(category: String) = category in neutral
}
