package app.dotledger.data

import android.content.Context
import app.dotledger.model.Account
import app.dotledger.model.Direction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("ledger", Context.MODE_PRIVATE)

    companion object {
        val DEFAULT_LOW = mapOf(
            Account.BKASH to 500_00L, Account.PHONE to 20_00L, Account.EBL to 5_000_00L, Account.DBBL to 5_000_00L,
        )

        /** Comma separated. Matching ignores case/separators; separated labels and verified DBBL number variants are supported. */
        val DEFAULT_SENDERS = mapOf(
            Account.BKASH to "bKash",
            Account.EBL to "EBL",
            Account.DBBL to "DBBL, 16216, 01841-016216, +8801841016216",
            Account.PHONE to "GP, Grameenphone, Robi, Airtel, Banglalink, BL, Teletalk, Telecharge, 121",
        )
    }

    private val _theme = MutableStateFlow(sp.getString("theme", "system") ?: "system")
    val theme: StateFlow<String> = _theme
    fun setTheme(v: String) {
        sp.edit().putString("theme", v).apply()
        _theme.value = v
    }

    fun senders(a: Account): String = sp.getString("senders_${a.name}", null) ?: DEFAULT_SENDERS[a].orEmpty()
    fun setSenders(a: Account, v: String) = sp.edit().putString("senders_${a.name}", v).apply()

    fun senderMap(): Map<Account, List<String>> = Account.smsAccounts.associateWith { a ->
        senders(a).split(',').map { it.trim() }.filter { it.isNotEmpty() }
    }

    var ussdCode: String
        get() = sp.getString("ussd", "") ?: ""
        set(v) = sp.edit().putString("ussd", v).apply()

    var simSubId: Int
        get() = sp.getInt("sim_sub", -1)
        set(v) = sp.edit().putInt("sim_sub", v).apply()

    /** Below this (paisa) the account shows red. */
    fun lowLimit(a: Account): Long = sp.getLong("low_${a.name}", DEFAULT_LOW[a] ?: 0L)
    fun setLowLimit(a: Account, paisa: Long) { require(paisa in 0..app.dotledger.model.Money.MAX_PAISA); sp.edit().putLong("low_${a.name}", paisa).putBoolean("alerted_${a.name}",false).apply() }

    /** First name used to greet the user; stays on the device. */
    private val _userName = MutableStateFlow(sp.getString("user_name", "Tanim") ?: "Tanim")
    val userName: StateFlow<String> = _userName
    fun setUserName(v: String) {
        sp.edit().putString("user_name", v.trim()).apply()
        _userName.value = v.trim()
    }

    /** "2026-11" when the summary for that month was announced. */
    var lastSummaryFor: String
        get() = sp.getString("summary_for", "") ?: ""
        set(v) = sp.edit().putString("summary_for", v).apply()

    /** When the inbox was last checked for SMS the live receiver may have missed (0 = never). */
    var lastSyncAt: Long
        get() = sp.getLong("last_sync", 0L)
        set(v) = sp.edit().putLong("last_sync", v).apply()

    /** "2026-11" when the statement reminder for that month was sent. */
    var lastStatementReminder: String
        get() = sp.getString("stmt_reminder", "") ?: ""
        set(v) = sp.edit().putString("stmt_reminder", v).apply()

    /** Data-format version the stored entries were last rebuilt for. */
    var rebuiltFor: Int
        get() = sp.getInt("rebuilt_for", 0)
        set(v) = sp.edit().putInt("rebuilt_for", v).apply()

    private val _tracking = MutableStateFlow(sp.getBoolean("tracking_enabled", true))
    val tracking: StateFlow<Boolean> = _tracking
    var trackingEnabled: Boolean
        get() = _tracking.value
        set(v) { sp.edit().putBoolean("tracking_enabled", v).commit(); _tracking.value = v }
    var trackingSince: Long
        get() = sp.getLong("tracking_since",0)
        set(v) { sp.edit().putLong("tracking_since",v).commit() }
    var generation: Long
        get() = sp.getLong("generation", 0)
        set(v) { sp.edit().putLong("generation", v).commit() }
    fun lowNotified(a: Account) = sp.getBoolean("alerted_${a.name}", false)
    fun setLowNotified(a: Account, value: Boolean) { sp.edit().putBoolean("alerted_${a.name}", value).apply() }
    fun exportValues(): Map<String, Any?> = sp.all.filterKeys { it != "generation" }
    fun replaceValues(values: Map<String, Any?>) {
        val gen = generation
        val edit = sp.edit().clear().putLong("generation", gen)
        for ((key, value) in values) when (value) {
            is String -> edit.putString(key,value)
            is Boolean -> edit.putBoolean(key,value)
            is Int -> edit.putInt(key,value)
            is Long -> edit.putLong(key,value)
        }
        check(edit.commit()) { "Could not save preferences" }
        _theme.value = sp.getString("theme", "system") ?: "system"
        _userName.value = sp.getString("user_name", "") ?: ""
        _tracking.value = sp.getBoolean("tracking_enabled", true)
    }

    fun customCats(d: Direction): List<String> =
        (sp.getString("cats_${d.name}", "") ?: "").split('\n').filter { it.isNotBlank() }

    fun addCustomCat(d: Direction, name: String) {
        val list = customCats(d)
        if (name.isBlank() || list.any { it.equals(name, true) }) return
        sp.edit().putString("cats_${d.name}", (list + name.trim()).joinToString("\n")).apply()
    }
}
