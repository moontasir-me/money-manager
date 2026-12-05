package app.dotledger.data

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class BackupRepository(private val db:AppDatabase,private val prefs:Prefs,private val mutations:Mutations) {
    private val tables=listOf("txns","balances","unmatched","rules","dues","statements","dps_events","statement_lines")
    private fun snapshot():ByteArray {
        val root=JSONObject().put("format","ledger-full").put("version",1).put("schema",7).put("createdAt",System.currentTimeMillis())
        val data=JSONObject();var size=0
        for(table in tables) {
            val list=JSONArray()
            db.openHelper.readableDatabase.query("SELECT * FROM `$table`").use { c ->
                while(c.moveToNext()) {
                    val row=JSONObject()
                    for(i in 0 until c.columnCount) row.put(c.getColumnName(i),when(c.getType(i)) {
                        Cursor.FIELD_TYPE_NULL -> JSONObject.NULL
                        Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                        Cursor.FIELD_TYPE_STRING -> c.getString(i)
                        else -> error("Unsupported backup value")
                    })
                    size+=row.toString().toByteArray().size;require(size<=BackupCrypto.MAX_BYTES-65536) { "Backup exceeds 32 MB" }
                    list.put(row)
                }
            };data.put(table,list)
        }
        val settings=JSONObject()
        for((k,v) in prefs.exportValues()) settings.put(k,JSONObject().put("type",when(v){is Int->"int";is Long->"long";is Boolean->"boolean";else->"string"}).put("value",v))
        return root.put("tables",data).put("preferences",settings).toString().toByteArray(Charsets.UTF_8)
    }
    /** If the process died after the DB commit, finish settings before writers start again. */
    fun completePendingRestore() {
        val pending=db.openHelper.readableDatabase.query("SELECT preferences FROM restore_journal WHERE id=1").use { c->if(c.moveToFirst())c.getString(0) else null } ?: return
        val json=JSONObject(pending);val values=linkedMapOf<String,Any?>()
        for(key in json.keys()) {
            val item=json.getJSONObject(key)
            values[key]=when(item.getString("type")){"int"->item.getInt("value");"long"->item.getLong("value");"boolean"->item.getBoolean("value");else->item.getString("value")}
        }
        prefs.replaceValues(values)
        db.openHelper.writableDatabase.execSQL("DELETE FROM restore_journal WHERE id=1")
    }

    suspend fun exportBytes(password:CharArray):ByteArray = withContext(Dispatchers.IO) { val bytes=mutations.run { snapshot() };try{BackupCrypto.encrypt(bytes,password)}finally{bytes.fill(0)} }
    suspend fun export(resolver:ContentResolver,uri:Uri,password:CharArray) = withContext(Dispatchers.IO) {
        val bytes=exportBytes(password)
        try { (resolver.openOutputStream(uri,"wt") ?: error("Could not create backup")).use{it.write(bytes)} } finally { bytes.fill(0);password.fill('\u0000') }
    }
    suspend fun restore(resolver:ContentResolver,uri:Uri,password:CharArray):Int = withContext(Dispatchers.IO) {
        try {
            val file=(resolver.openInputStream(uri) ?: error("Could not open backup")).use { input ->
                val out=java.io.ByteArrayOutputStream();val buffer=ByteArray(8192)
                while(true){val n=input.read(buffer);if(n<0)break;require(out.size()+n<=BackupCrypto.MAX_BYTES+64){"Backup too large"};out.write(buffer,0,n)};out.toByteArray()
            }
            restoreBytes(file,password)
        } finally { password.fill('\u0000') }
    }
    suspend fun restoreBytes(file:ByteArray,password:CharArray):Int = withContext(Dispatchers.IO) {
        val plain=try{BackupCrypto.decrypt(file,password)}catch(e:javax.crypto.AEADBadTagException){throw IllegalArgumentException("Wrong password or damaged backup. Nothing was restored.")}
        val root=try{JSONObject(plain.toString(Charsets.UTF_8))}finally{plain.fill(0)}
        require(root.optString("format")=="ledger-full" && root.optInt("version")==1 && root.optInt("schema") in 6..7){"Unsupported backup version"}
        val data=root.getJSONObject("tables");require(data.keys().asSequence().toSet()==tables.toSet()) {"Incomplete backup"}
        val prepared=linkedMapOf<String,Pair<List<String>,List<Array<Any?>>>>();var count=0
        for(table in tables) {
            val columns=mutableListOf<String>();val types=mutableMapOf<String,String>();val required=hashSetOf<String>()
            db.openHelper.readableDatabase.query("PRAGMA table_info(`$table`)").use { c-> while(c.moveToNext()){val name=c.getString(1);columns+=name;types[name]=c.getString(2);if(c.getInt(3)!=0)required+=name} }
            val rows=data.getJSONArray(table);require(rows.length()<=200000)
            val list=mutableListOf<Array<Any?>>()
            for(i in 0 until rows.length()) {
                val row=rows.getJSONObject(i)
                if(root.getInt("schema")==6 && table=="statements") {
                    require(!row.has("descriptionOnly")){"Invalid legacy statement columns"}
                    row.put("descriptionOnly",1)
                }
                require(row.keys().asSequence().toSet()==columns.toSet()){ "Invalid $table columns" }
                val values=columns.map<String,Any?> { col ->
                    val v=row.opt(col)
                    if(v==JSONObject.NULL){require(col !in required);null}
                    else if(types[col]=="INTEGER") {
                        require(v is Number && v.toString().matches(Regex("-?[0-9]+"))) { "Invalid number" }
                        val n=v.toString().toLong()
                        if(col in setOf("amount","fee","balance","balanceAfter","closing","principal","paid")) require(n in -app.dotledger.model.Money.MAX_PAISA..app.dotledger.model.Money.MAX_PAISA)
                        if(col in setOf("fee","paid","principal"))require(n>=0)
                        if(col=="id")require(n>0)
                        if(col in setOf("deleted","categoryLocked","active","userStopped","weekly","descriptionOnly"))require(n==0L||n==1L)
                        if(col=="everyDays")require(n in 0..3660)
                        if(col=="seconds")require(n in 0..86399)
                        if(col in setOf("timestamp","receivedAt","createdAt","importedAt")) require(n in 0..32503680000000L)
                        if(col in setOf("day","coverageEnd","firstDue","nextDue"))require(n in -36525..365243L)
                        n
                    } else { require(v is String && v.length<=20000){"Invalid text"};v }
                }.toTypedArray()
                fun value(name:String)=row.optString(name)
                if("account" in columns)require(value("account") in app.dotledger.model.Account.entries.map{it.name})
                if("direction" in columns)require(value("direction") in listOf("IN","OUT"))
                if(table=="txns")require(value("source") in listOf("SMS","MANUAL","STATEMENT") && row.getLong("amount")>0)
                if(table=="balances")require(value("kind") in listOf("SMS","USSD","MANUAL","STATEMENT"))
                list.add(values);count++
            };prepared[table]=columns to list
        }
        val settings=root.getJSONObject("preferences");val values=linkedMapOf<String,Any?>()
        for(k in settings.keys()) {
            require(k in setOf("theme","user_name","ussd","sim_sub","last_ussd","summary_for","last_sync","stmt_reminder","rebuilt_for","tracking_enabled","tracking_since") || k.startsWith("senders_") || k.startsWith("low_") || k.startsWith("cats_") || k.startsWith("alerted_")) {"Unknown preference"}
            val s=settings.getJSONObject(k);val v=s.get("value")
            values[k]=when(s.getString("type")){"int"->s.getInt("value");"long"->s.getLong("value");"boolean"->{require(v is Boolean);v};"string"->{require(v is String&&v.length<=10000);v};else->error("Invalid preference type")}
        }
        for((k,v) in values) {
            when {
                k=="tracking_enabled" || k.startsWith("alerted_") -> require(v is Boolean)
                k.startsWith("low_") -> require(v is Long && v in 0..app.dotledger.model.Money.MAX_PAISA)
                k in setOf("last_sync","tracking_since") -> require(v is Long && v in 0..32503680000000L)
                k=="sim_sub" -> require(v is Int && v>=-1)
                k=="rebuilt_for" -> require(v is Int && v in 0..1000)
                else -> require(v is String)
            }
        }
        require(values["theme"]==null || values["theme"] in listOf("light","dark","system"))
        mutations.restoreTransaction(block = {
            prefs.generation+=1
            for(table in tables.reversed())db.openHelper.writableDatabase.execSQL("DELETE FROM `$table`")
            for((table,pair) in prepared) {
                val (columns,rows)=pair
                val sql="INSERT INTO `$table` ("+columns.joinToString(","){"`$it`"}+") VALUES ("+columns.joinToString(","){"?"}+")"
                for(row in rows)db.openHelper.writableDatabase.execSQL(sql,row)
            }
            db.openHelper.writableDatabase.execSQL("INSERT OR REPLACE INTO restore_journal(id,preferences) VALUES(1,?)",arrayOf(settings.toString()))
        }, complete = { completePendingRestore() })
        db.invalidationTracker.refreshVersionsAsync()
        count
    }
}
