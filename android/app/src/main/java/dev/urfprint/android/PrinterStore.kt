package dev.urfprint.android

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Persists manually added printers (and caches mDNS-discovered capabilities). */
class PrinterStore(context: Context) {
    private val prefs = context.getSharedPreferences("printers", Context.MODE_PRIVATE)

    fun all(): List<Printer> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { Printer.fromJson(arr.getJSONObject(it)) }
        }.getOrDefault(emptyList())
    }

    fun byId(id: String): Printer? = all().firstOrNull { it.id == id }

    fun upsert(printer: Printer) {
        val list = all().filterNot { it.id == printer.id }.toMutableList()
        list.add(printer)
        save(list)
    }

    fun remove(id: String) {
        save(all().filterNot { it.id == id })
    }

    private fun save(list: List<Printer>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY, arr.toString()).apply()
    }

    companion object {
        private const val KEY = "list"
    }
}
