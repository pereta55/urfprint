package dev.urfprint.android

import dev.urfprint.core.ipp.PrinterAddress
import dev.urfprint.core.ipp.PrinterCaps
import dev.urfprint.core.ipp.PwgMedia
import org.json.JSONArray
import org.json.JSONObject

/** A known printer and its capabilities, as of the last time it answered. */
data class Printer(
    val id: String,
    val address: PrinterAddress,
    val name: String,
    /** Added by hand, as opposed to found with mDNS. */
    val manual: Boolean,
    val location: String?,
    val color: Boolean,
    val gray: Boolean,
    val dpi: Int,
    val media: List<PwgMedia>,
    val marginMils: Int,
) {
    val uri: String get() = address.uri

    constructor(id: String, address: PrinterAddress, fallbackName: String, manual: Boolean, caps: PrinterCaps) : this(
        id = id,
        address = address,
        name = caps.name ?: fallbackName,
        manual = manual,
        location = caps.location,
        color = caps.color,
        gray = caps.gray,
        dpi = caps.dpi,
        media = caps.media.ifEmpty { FALLBACK_MEDIA },
        marginMils = caps.marginMils,
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("uri", address.uri)
        put("uuid", address.uuid)
        put("ip", address.ip)
        put("guessedPath", address.guessedPath)
        put("name", name)
        put("manual", manual)
        put("location", location)
        put("color", color)
        put("gray", gray)
        put("dpi", dpi)
        put("media", JSONArray(media.map { it.keyword }))
        put("marginMils", marginMils)
    }

    companion object {
        private val FALLBACK_MEDIA =
            listOf("iso_a4_210x297mm", "na_letter_8.5x11in").mapNotNull(PwgMedia::parse)

        fun fromJson(o: JSONObject): Printer {
            val media = o.getJSONArray("media")
            return Printer(
                id = o.getString("id"),
                address = PrinterAddress(
                    uri = o.getString("uri"),
                    uuid = o.stringOrNull("uuid"),
                    ip = o.stringOrNull("ip"),
                    // Version 0.1.0 didn't record it. It never checked the path of manual printers.
                    guessedPath = o.optBoolean("guessedPath", o.getBoolean("manual")),
                ),
                name = o.getString("name"),
                manual = o.getBoolean("manual"),
                location = o.stringOrNull("location"),
                color = o.getBoolean("color"),
                gray = o.getBoolean("gray"),
                dpi = o.getInt("dpi"),
                media = (0 until media.length()).mapNotNull { PwgMedia.parse(media.getString(it)) },
                marginMils = o.getInt("marginMils"),
            )
        }

        private fun JSONObject.stringOrNull(key: String): String? = if (isNull(key)) null else getString(key)
    }
}
