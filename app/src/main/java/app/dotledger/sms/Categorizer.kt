package app.dotledger.sms

import app.dotledger.model.Account
import app.dotledger.model.Categories
import app.dotledger.model.Direction

/** Picks a starting category. The user can change it; "remember" rules always win. */
object Categorizer {

    private fun words(vararg w: String) = Regex("(?i)\\b(" + w.joinToString("|") { it.replace(" ", "\\s+") } + ")\\b")

    private val MERCHANTS: List<Pair<Regex, String>> = listOf(
        words("foodpanda", "pathao food", "hungrynaki", "kfc", "pizza", "burger", "restaurant", "cafe",
            "coffee", "kacchi", "biryani", "sultan", "star kabab", "bakery") to "Food",
        words("shwapno", "chaldal", "agora", "meena bazar", "unimart", "othoba", "grocery", "super shop",
            "supershop") to "Groceries",
        words("uber", "pathao", "obhai", "shohoz", "bus", "railway", "train", "fuel", "petrol", "octane",
            "cng", "metro", "rapid pass", "parking", "toll") to "Transport",
        words("daraz", "aarong", "bata", "apex", "yellow", "pickaboo", "rokomari", "mall", "store", "shop",
            "fashion") to "Shopping",
        words("desco", "dpdc", "wasa", "titas", "nesco", "bpdb", "palli bidyut", "electricity", "gas bill",
            "internet", "broadband", "wifi", "link3", "carnival", "bill") to "Bills",
        words("recharge", "grameenphone", "robi", "banglalink", "airtel", "teletalk") to "Mobile",
        words("pharmacy", "pharma", "hospital", "clinic", "diagnostic", "medical", "doctor", "lazz") to "Health",
        words("school", "college", "university", "tuition", "course", "exam") to "Education",
        words("netflix", "spotify", "youtube", "cinema", "cineplex", "steam", "playstation", "hoichoi",
            "chorki", "google play", "apple") to "Entertainment",
    )

    private val SELF_IN_BKASH = words("add money", "addmoney", "from bank", "bank to bkash", "card to bkash", "from card")
    private val SELF_OUT_BKASH = words("transfer to bank", "bkash to bank", "to bank")
    private val SELF_BANK = words("bkash", "add money", "addmoney", "mfs transfer", "to rocket", "own account", "own a/c")
    private val CASH = words("cash out", "cash-out", "cashout", "atm", "withdrawn", "withdrawal", "withdraw")
    private val CASH_IN = words("cash in", "cash-in", "cashin")
    private val SENT = words("send money", "sent", "transfer", "transferred", "fund transfer")
    private val SHOP = words("payment", "purchase", "purchased", "pos", "e-com", "ecom", "merchant")
    private val FEES = words("fee", "charge", "charges", "vat", "annual fee")
    private val CALL = Regex("(?i)সময়|কাটা হয়েছে|\\bcall\\b|\\bduration\\b|\\bminutes?\\b")

    fun categorize(
        account: Account,
        direction: Direction,
        body: String,
        counterparty: String?,
        rules: Map<String, String>,
        tag: TxnTag? = null,
    ): String {
        when (tag) {
            TxnTag.DPS -> return Categories.DPS
            TxnTag.LOAN_REPAY -> return Categories.LOAN_REPAY
            TxnTag.LOAN_IN -> return Categories.LOAN
            null -> Unit
        }
        val cp = counterparty?.trim()?.lowercase()
        if (cp != null) rules[cp]?.let { return it }
        val lower = body.lowercase()
        for ((k, v) in rules) if (k.length >= 3 && lower.contains(k)) return v

        if (account == Account.PHONE) return when {
            direction == Direction.IN -> Categories.TOP_UP
            CALL.containsMatchIn(body) -> Categories.CALL
            else -> "Mobile"
        }

        // Moves between your own wallets / accounts.
        when (account) {
            Account.BKASH -> {
                if (direction == Direction.IN && SELF_IN_BKASH.containsMatchIn(body)) return Categories.SELF_TRANSFER
                if (direction == Direction.OUT && SELF_OUT_BKASH.containsMatchIn(body)) return Categories.SELF_TRANSFER
            }
            Account.EBL, Account.DBBL -> if (SELF_BANK.containsMatchIn(body)) return Categories.SELF_TRANSFER
            else -> Unit
        }

        return if (direction == Direction.OUT) {
            MERCHANTS.firstOrNull { it.first.containsMatchIn(body) }?.second
                ?: when {
                    CASH.containsMatchIn(body) -> "Cash"
                    SENT.containsMatchIn(body) -> "Sent"
                    SHOP.containsMatchIn(body) -> "Shopping"
                    FEES.containsMatchIn(body) -> "Fees"
                    else -> "Other"
                }
        } else {
            when {
                lower.contains("salary") -> "Salary"
                lower.contains("cashback") -> "Cashback"
                lower.contains("refund") || lower.contains("revers") -> "Refund"
                lower.contains("interest") -> "Interest"
                CASH_IN.containsMatchIn(body) -> Categories.SELF_TRANSFER
                // bKash statements list money sent to you as an incoming "Send Money".
                lower.contains("send money") -> "Received"
                lower.contains("remittance") || lower.contains("received") || lower.contains("credited") ||
                    lower.contains("deposit") -> "Received"
                else -> "Other Income"
            }
        }
    }
}
