package dev.urfprint.android

import android.content.Context
import org.json.JSONArray

/** Persists printers: the ones added by hand, and the ones found with mDNS (as a cache). */
class PrinterStore(context: Context) {
    private val prefs = context.getSharedPreferences("printers", Context.MODE_PRIVATE)

    init {
        mergeDuplicates()
    }

    fun all(): List<Printer> = synchronized(LOCK) {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { Printer.fromJson(arr.getJSONObject(it)) }
        }.getOrDefault(emptyList())
    }

    fun byId(id: String): Printer? = all().firstOrNull { it.id == id }

    /**
     * Add a printer that has just answered, or update the entry that it already has, whether it was
     * added by hand or found with mDNS. Returns the entry, which keeps its previous id: Android
     * remembers printers by id.
     */
    fun upsert(printer: Printer): Printer = synchronized(LOCK) {
        val list = all()
        val same = list.filter { it.id == printer.id || it.address.isSamePrinter(printer.address) }
        val kept = same.firstOrNull { it.manual } ?: same.firstOrNull()
        val merged = printer.copy(id = kept?.id ?: printer.id, manual = printer.manual || kept?.manual == true)
        save(if (kept == null) list + merged else (list - (same - kept).toSet()).map { if (it == kept) merged else it })
        merged
    }

    /** Merge the duplicates saved by version 0.1.0. The address found with mDNS is the right one. */
    private fun mergeDuplicates() = synchronized(LOCK) {
        val list = all()
        val merged = list.filter { it.manual }.map { m ->
            val found = list.firstOrNull { !it.manual && it.address.isSamePrinter(m.address) }
            if (found == null) m else m.copy(address = found.address)
        }
        val result = merged + list.filter { p -> !p.manual && merged.none { it.address.isSamePrinter(p.address) } }
        if (result.size < list.size) save(result)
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
