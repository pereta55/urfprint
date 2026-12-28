package dev.urfprint.android

import dev.urfprint.core.ipp.PrinterCaps
import dev.urfprint.core.ipp.PwgMedia
import org.json.JSONArray
import org.json.JSONObject

/** A known printer and its capabilities, as of the last time it answered. */
data class Printer(
    val id: String,
    /** Full IPP URI, e.g. `ipp://192.168.1.39:631/Epson_IPP_Printer`. */
    val uri: String,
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
    constructor(id: String, uri: String, fallbackName: String, manual: Boolean, caps: PrinterCaps) : this(
        id = id,
        uri = uri,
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
        put("uri", uri)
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
                uri = o.getString("uri"),
                name = o.getString("name"),
                manual = o.getBoolean("manual"),
                location = if (o.isNull("location")) null else o.getString("location"),
                color = o.getBoolean("color"),
                gray = o.getBoolean("gray"),
                dpi = o.getInt("dpi"),
                media = (0 until media.length()).mapNotNull { PwgMedia.parse(media.getString(it)) },
                marginMils = o.getInt("marginMils"),
            )
        }
    }
}
