package app.dotledger.data

/** Quoting alone does not prevent a spreadsheet from executing a user-supplied formula. */
object Csv {
    fun cell(value: String?): String {
        val raw = value.orEmpty()
        val leading = raw.trimStart().firstOrNull()
        val safe = if (leading in listOf('=', '+', '-', '@') || raw.firstOrNull() in listOf('\t', '\r', '\n')) "'$raw" else raw
        return "\"" + safe.replace("\"", "\"\"") + "\""
    }
}
