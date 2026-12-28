package dev.urfprint.android

import android.content.Context
import org.json.JSONArray

/** Persists printers: the ones added by hand, and the ones found with mDNS (as a cache). */
class PrinterStore(context: Context) {
    private val prefs = context.getSharedPreferences("printers", Context.MODE_PRIVATE)

    fun all(): List<Printer> = synchronized(LOCK) {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { Printer.fromJson(arr.getJSONObject(it)) }
        }.getOrDefault(emptyList())
    }

    fun byId(id: String): Printer? = all().firstOrNull { it.id == id }

    /** Add or replace a printer, keeping the order of the list. */
    fun upsert(printer: Printer) = synchronized(LOCK) {
        val list = all()
        val known = list.any { it.id == printer.id }
        save(if (known) list.map { if (it.id == printer.id) printer else it } else list + printer)
    }

    fun remove(id: String) = synchronized(LOCK) { save(all().filterNot { it.id == id }) }

    private fun save(list: List<Printer>) {
        prefs.edit().putString(KEY, JSONArray(list.map { it.toJson() }).toString()).apply()
    }

    private companion object {
        const val KEY = "list"

        /** The service and the activity each have an instance, in the same process. */
        val LOCK = Any()
    }
}
