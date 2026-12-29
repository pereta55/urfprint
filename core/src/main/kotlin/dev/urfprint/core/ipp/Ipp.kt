package dev.urfprint.core.ipp

import dev.urfprint.core.readUInt32BE
import dev.urfprint.core.writeUInt32BE
import java.io.ByteArrayOutputStream

/** IPP value tags (PWG 5100.1). */
object IppTag {
    const val OPERATION_ATTRIBUTES = 0x01
    const val JOB_ATTRIBUTES = 0x02
    const val END_OF_ATTRIBUTES = 0x03
    const val PRINTER_ATTRIBUTES = 0x04
    const val UNSUPPORTED_ATTRIBUTES = 0x05

    const val INTEGER = 0x21
    const val BOOLEAN = 0x22
    const val ENUM = 0x23
    const val OCTET_STRING = 0x30
    const val RESOLUTION = 0x32
    const val RANGE_OF_INTEGER = 0x33
    const val BEGIN_COLLECTION = 0x34
    const val END_COLLECTION = 0x37
    const val TEXT_WITHOUT_LANGUAGE = 0x41
    const val NAME_WITHOUT_LANGUAGE = 0x42
    const val KEYWORD = 0x44
    const val URI = 0x45
    const val CHARSET = 0x47
    const val NATURAL_LANGUAGE = 0x48
    const val MIME_MEDIA_TYPE = 0x49
    const val MEMBER_NAME = 0x4A
}

/** IPP operation ids. */
object IppOperation {
    const val PRINT_JOB = 0x0002
    const val VALIDATE_JOB = 0x0004
    const val CREATE_JOB = 0x0005
    const val SEND_DOCUMENT = 0x0006
    const val CANCEL_JOB = 0x0008
    const val GET_JOB_ATTRIBUTES = 0x0009
    const val GET_JOBS = 0x000A
    const val GET_PRINTER_ATTRIBUTES = 0x000B

    fun name(op: Int): String = when (op) {
        PRINT_JOB -> "Print-Job"
        VALIDATE_JOB -> "Validate-Job"
        CREATE_JOB -> "Create-Job"
        SEND_DOCUMENT -> "Send-Document"
        CANCEL_JOB -> "Cancel-Job"
        GET_JOB_ATTRIBUTES -> "Get-Job-Attributes"
        GET_JOBS -> "Get-Jobs"
        GET_PRINTER_ATTRIBUTES -> "Get-Printer-Attributes"
        else -> "0x%04x".format(op)
    }

    fun statusName(code: Int): String = when (code) {
        0x0000 -> "successful-ok"
        0x0001 -> "successful-ok-ignored-or-substituted-attributes"
        0x0002 -> "successful-ok-conflicting-attributes"
        0x0400 -> "client-error-bad-request"
        0x0401 -> "client-error-forbidden"
        0x0402 -> "client-error-not-authenticated"
        0x0403 -> "client-error-not-authorized"
        0x0404 -> "client-error-not-possible"
        0x0405 -> "client-error-timeout"
        0x0406 -> "client-error-not-found"
        0x0407 -> "client-error-gone"
        0x0408 -> "client-error-request-entity-too-large"
        0x0409 -> "client-error-request-value-too-long"
        0x040A -> "client-error-document-format-not-supported"
        0x040B -> "client-error-attributes-or-values-not-supported"
        0x040C -> "client-error-uri-scheme-not-supported"
        0x040D -> "client-error-charset-not-supported"
        0x040E -> "client-error-conflicting-attributes"
        0x040F -> "client-error-compression-not-supported"
        0x0410 -> "client-error-compression-error"
        0x0411 -> "client-error-document-format-error"
        0x0412 -> "client-error-document-access-error"
        0x0500 -> "server-error-internal-error"
        0x0501 -> "server-error-operation-not-supported"
        0x0502 -> "server-error-service-unavailable"
        0x0503 -> "server-error-version-not-supported"
        0x0504 -> "server-error-device-error"
        0x0505 -> "server-error-temporary-error"
        0x0506 -> "server-error-not-accepting-jobs"
        0x0507 -> "server-error-busy"
        0x0508 -> "server-error-job-canceled"
        0x0509 -> "server-error-multiple-document-jobs-not-supported"
        else -> "0x%04x".format(code)
    }
}

/** Builds an IPP request body. */
class IppRequest(
    private val operation: Int,
    private val requestId: Int,
    // 1.1 is what every IPP printer must accept; older ones refuse 2.0.
    private val version: Int = 0x0101,
) {
    private val out = ByteArrayOutputStream()
    private var terminated = false

    init {
        writeU16(version)
        writeU16(operation)
        out.writeUInt32BE(requestId)
    }

    fun group(delimiter: Int): IppRequest = apply {
        check(!terminated) { "attributes already terminated" }
        out.write(delimiter)
    }

    /** First group with the mandatory charset/natural-language/printer-uri triple. */
    fun operationGroup(printerUri: String, jobId: Int? = null, userName: String = IppRequests.USER): IppRequest {
        group(IppTag.OPERATION_ATTRIBUTES)
        string(IppTag.CHARSET, "attributes-charset", "utf-8")
        string(IppTag.NATURAL_LANGUAGE, "attributes-natural-language", "en")
        string(IppTag.URI, "printer-uri", printerUri)
        if (jobId != null) int("job-id", jobId)
        string(IppTag.NAME_WITHOUT_LANGUAGE, "requesting-user-name", userName)
        return this
    }

    fun string(valueTag: Int, name: String, value: String): IppRequest = attr(valueTag, name, value.toByteArray(Charsets.UTF_8))

    fun int(name: String, value: Int, tag: Int = IppTag.INTEGER): IppRequest {
        val v = byteArrayOf(
            (value ushr 24).toByte(), (value ushr 16).toByte(),
            (value ushr 8).toByte(), value.toByte(),
        )
        return attr(tag, name, v)
    }

    fun bool(name: String, value: Boolean): IppRequest = attr(IppTag.BOOLEAN, name, byteArrayOf(if (value) 1 else 0))

    fun keyword(name: String, value: String) = string(IppTag.KEYWORD, name, value)
    fun mime(name: String, value: String) = string(IppTag.MIME_MEDIA_TYPE, name, value)
    fun name(name: String, value: String) = string(IppTag.NAME_WITHOUT_LANGUAGE, name, value)
    fun uri(name: String, value: String) = string(IppTag.URI, name, value)
    fun keywords(name: String, values: Collection<String>): IppRequest {
        // 1setOf: only the first value carries the name (RFC 8010, section 3.1.5).
        values.forEachIndexed { i, v ->
            attr(IppTag.KEYWORD, if (i == 0) name else "", v.toByteArray(Charsets.UTF_8))
        }
        return this
    }

    fun resolution(name: String, xDpi: Int, yDpi: Int): IppRequest {
        val v = ByteArray(9)
        v[0] = (xDpi ushr 24).toByte(); v[1] = (xDpi ushr 16).toByte(); v[2] = (xDpi ushr 8).toByte(); v[3] = xDpi.toByte()
        v[4] = (yDpi ushr 24).toByte(); v[5] = (yDpi ushr 16).toByte(); v[6] = (yDpi ushr 8).toByte(); v[7] = yDpi.toByte()
        v[8] = 3 // chad = dots-per-inch
        return attr(IppTag.RESOLUTION, name, v)
    }

    fun rangeOfInteger(name: String, lower: Int, upper: Int): IppRequest {
        val v = ByteArray(8)
        v[0] = (lower ushr 24).toByte(); v[1] = (lower ushr 16).toByte(); v[2] = (lower ushr 8).toByte(); v[3] = lower.toByte()
        v[4] = (upper ushr 24).toByte(); v[5] = (upper ushr 16).toByte(); v[6] = (upper ushr 8).toByte(); v[7] = upper.toByte()
        return attr(IppTag.RANGE_OF_INTEGER, name, v)
    }

    /** A `collection` attribute: a group of named values, possibly nested. */
    fun collection(name: String, members: CollectionBuilder.() -> Unit): IppRequest {
        attr(IppTag.BEGIN_COLLECTION, name, ByteArray(0))
        CollectionBuilder().members()
        return attr(IppTag.END_COLLECTION, "", ByteArray(0))
    }

    /** Inside a collection the name of a member is itself a value (RFC 8010, section 3.1.6). */
    inner class CollectionBuilder {
        fun int(name: String, value: Int) { member(name); this@IppRequest.int("", value) }
        fun keyword(name: String, value: String) { member(name); this@IppRequest.keyword("", value) }
        fun collection(name: String, members: CollectionBuilder.() -> Unit) {
            member(name)
            this@IppRequest.collection("", members)
        }

        private fun member(name: String) { string(IppTag.MEMBER_NAME, "", name) }
    }

    /** Serialize header+attributes; appends the end-of-attributes tag exactly once. */
    fun build(): ByteArray {
        if (!terminated) {
            out.write(IppTag.END_OF_ATTRIBUTES)
            terminated = true
        }
        return out.toByteArray()
    }

    /** Serialize header+attributes followed by the document payload (for Print-Job/Send-Document). */
    fun buildWithDocument(document: ByteArray): ByteArray {
        val head = build()
        val all = ByteArray(head.size + document.size)
        System.arraycopy(head, 0, all, 0, head.size)
        System.arraycopy(document, 0, all, head.size, document.size)
        return all
    }

    private fun attr(valueTag: Int, name: String, value: ByteArray): IppRequest {
        check(!terminated) { "attributes already terminated" }
        val n = name.toByteArray(Charsets.US_ASCII)
        out.write(valueTag)
        writeU16(n.size)
        out.write(n)
        writeU16(value.size)
        out.write(value)
        return this
    }

    private fun writeU16(v: Int) {
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }
}

class IppValue(val valueTag: Int, val name: String, val value: ByteArray) {
    fun asString(): String = String(value, Charsets.UTF_8)
    fun asInt(): Int =
        when (value.size) {
            1 -> value[0].toInt() and 0xFF
            2 -> ((value[0].toInt() and 0xFF) shl 8) or (value[1].toInt() and 0xFF)
            4 -> ((value[0].toInt() and 0xFF) shl 24) or ((value[1].toInt() and 0xFF) shl 16) or
                ((value[2].toInt() and 0xFF) shl 8) or (value[3].toInt() and 0xFF)
            else -> error("not an integer value of length ${value.size}")
        }

    fun asBoolean(): Boolean = value.size == 1 && value[0].toInt() != 0

    /** Cross-feed dpi of a `resolution` value, or null if it isn't one with square pixels. */
    fun asSquareDpi(): Int? {
        if (valueTag != IppTag.RESOLUTION || value.size != 9) return null
        val x = value.readUInt32BE(0)
        val y = value.readUInt32BE(4)
        if (x != y) return null
        return when (value[8].toInt()) {
            3 -> x
            4 -> Math.round(x * 2.54f)     // dots per centimetre
            else -> null
        }
    }

    override fun toString(): String = "$name=${asString()}"
}

class IppResponse(
    val version: Int,
    val statusCode: Int,
    val requestId: Int,
    val attributes: List<IppValue>,
) {
    val statusName: String get() = IppOperation.statusName(statusCode)
    val isSuccess: Boolean get() = statusCode in 0x0000..0x00FF

    fun first(name: String): IppValue? = attributes.firstOrNull { it.name == name }
    fun all(name: String): List<IppValue> = attributes.filter { it.name == name }
    fun strings(name: String): List<String> = all(name).map { it.asString() }
    fun ints(name: String): List<Int> = all(name).map { it.asInt() }
}

object IppDecoder {

    fun parse(bytes: ByteArray): IppResponse {
        require(bytes.size >= 8) { "IPP response too short (${bytes.size} bytes)" }
        val version = ((bytes[0].toInt() and 0xFF) shl 8) or (bytes[1].toInt() and 0xFF)
        val status = ((bytes[2].toInt() and 0xFF) shl 8) or (bytes[3].toInt() and 0xFF)
        val requestId = ((bytes[4].toInt() and 0xFF) shl 24) or ((bytes[5].toInt() and 0xFF) shl 16) or
            ((bytes[6].toInt() and 0xFF) shl 8) or (bytes[7].toInt() and 0xFF)

        val attrs = ArrayList<IppValue>()
        var lastName = ""
        var p = 8
        while (p < bytes.size) {
            val tag = bytes[p].toInt() and 0xFF
            if (tag == IppTag.END_OF_ATTRIBUTES) break
            if (tag <= 0x0F) {         // group delimiter
                p++
                continue
            }
            require(p + 3 <= bytes.size) { "truncated attribute header at $p" }
            val nameLen = ((bytes[p + 1].toInt() and 0xFF) shl 8) or (bytes[p + 2].toInt() and 0xFF)
            p += 3
            require(p + nameLen + 2 <= bytes.size) { "truncated attribute name at $p" }
            // An empty name means "another value of the previous attribute".
            val name = if (nameLen == 0) lastName else String(bytes, p, nameLen, Charsets.UTF_8)
            lastName = name
            p += nameLen
            val valueLen = ((bytes[p].toInt() and 0xFF) shl 8) or (bytes[p + 1].toInt() and 0xFF)
            p += 2
            require(p + valueLen <= bytes.size) { "truncated attribute value at $p" }
            attrs += IppValue(tag, name, bytes.copyOfRange(p, p + valueLen))
            p += valueLen
        }
        return IppResponse(version, status, requestId, attrs)
    }
}

/** What to print on, beyond the size, when the user has chosen it. */
data class MediaOptions(
    /** `media-type` keyword, or null for the printer's default. */
    val type: String? = null,
    val borderless: Boolean = false,
)

/** Convenience builders for the operations the plugin needs. */
object IppRequests {
    /** Printers let a job be cancelled only by the user who sent it. */
    const val USER = "android"

    fun getPrinterAttributes(printerUri: String, requestId: Int, requested: List<String>? = null): IppRequest {
        val r = IppRequest(IppOperation.GET_PRINTER_ATTRIBUTES, requestId)
        r.operationGroup(printerUri)
        if (requested != null) r.keywords("requested-attributes", requested)
        return r
    }

    fun printJob(
        printerUri: String,
        requestId: Int,
        jobName: String,
        documentFormat: String,
        media: PwgMedia? = null,
        options: MediaOptions = MediaOptions(),
    ): IppRequest {
        val r = IppRequest(IppOperation.PRINT_JOB, requestId)
        r.operationGroup(printerUri)
        r.name("job-name", jobName)
        r.mime("document-format", documentFormat)
        r.group(IppTag.JOB_ATTRIBUTES)
        if (media != null && options == MediaOptions()) {
            r.keyword("media", media.keyword)
        } else if (media != null) {
            // "media" and "media-col" exclude each other.
            r.collection("media-col") {
                collection("media-size") {
                    int("x-dimension", media.width)
                    int("y-dimension", media.height)
                }
                options.type?.let { keyword("media-type", it) }
                if (options.borderless) for (side in PrinterCaps.SIDES) int("media-$side-margin", 0)
            }
        }
        return r
    }

    fun getJobAttributes(printerUri: String, requestId: Int, jobId: Int): IppRequest =
        IppRequest(IppOperation.GET_JOB_ATTRIBUTES, requestId)
            .operationGroup(printerUri, jobId)
            .keywords("requested-attributes", JobStatus.REQUESTED)

    /** The unfinished jobs of the printer. */
    fun getJobs(printerUri: String, requestId: Int): IppRequest =
        IppRequest(IppOperation.GET_JOBS, requestId)
            .operationGroup(printerUri)
            .keyword("which-jobs", "not-completed")
            .keywords("requested-attributes", listOf("job-id", "job-name", "job-originating-user-name"))

    fun cancelJob(printerUri: String, requestId: Int, jobId: Int): IppRequest =
        IppRequest(IppOperation.CANCEL_JOB, requestId).operationGroup(printerUri, jobId)
}
