package dev.urfprint.android

import org.json.JSONArray
import org.json.JSONObject

/** A configured IPP printer and the subset of its capabilities the plugin cares about. */
data class Printer(
    val id: String,
    val name: String,
    /** Full IPP URI, e.g. `ipp://192.168.1.39:631/Epson_IPP_Printer`. */
    val uri: String,
    val location: String? = null,
    /** `document-format-supported` values. */
    val formats: Set<String> = emptySet(),
    /** `urf-supported` keyword list. */
    val urfSupported: List<String> = emptyList(),
    /** `printer-resolution-supported`, dpi (x == y). */
    val resolutions: List<Int> = emptyList(),
    val color: Boolean = false,
    val duplex: Boolean = false,
) {
    val supportsUrf: Boolean get() = formats.isEmpty() || "image/urf" in formats
    val supportsPcl5: Boolean get() = "application/vnd.hp-PCL" in formats

    /** URF "RS360" style keyword, else first advertised resolution, else 360. */
    val preferredDpi: Int
        get() {
            urfSupported.firstOrNull { it.startsWith("RS") }?.drop(2)?.toIntOrNull()?.let { return it }
            return resolutions.firstOrNull { it == 360 } ?: resolutions.firstOrNull() ?: 360
        }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("uri", uri)
        put("location", location)
        put("formats", JSONArray(formats.toList()))
        put("urfSupported", JSONArray(urfSupported))
        put("resolutions", JSONArray(resolutions))
        put("color", color)
        put("duplex", duplex)
    }

    companion object {
        fun fromJson(o: JSONObject): Printer = Printer(
            id = o.getString("id"),
            name = o.getString("name"),
            uri = o.getString("uri"),
            location = o.optString("location").ifEmpty { null },
            formats = o.optJSONArray("formats").toStringSet(),
            urfSupported = o.optJSONArray("urfSupported").toStringList(),
            resolutions = o.optJSONArray("resolutions").toIntList(),
            color = o.optBoolean("color"),
            duplex = o.optBoolean("duplex"),
        )
    }
}

private fun JSONArray?.toStringSet(): Set<String> {
    if (this == null) return emptySet()
    return (0 until length()).map { getString(it) }.toSet()
}

private fun JSONArray?.toStringList(): List<String> {
    if (this == null) return emptyList()
    return (0 until length()).map { getString(it) }
}

private fun JSONArray?.toIntList(): List<Int> {
    if (this == null) return emptyList()
    return (0 until length()).map { getInt(it) }
}
