package dev.urfprint.android

import dev.urfprint.core.UrfEncoder
import dev.urfprint.core.UrfFormat
import dev.urfprint.core.ipp.IppDecoder
import dev.urfprint.core.ipp.IppRequest
import dev.urfprint.core.ipp.IppRequests
import dev.urfprint.core.ipp.IppResponse
import dev.urfprint.core.ipp.JobStatus
import dev.urfprint.core.ipp.MediaOptions
import dev.urfprint.core.ipp.PrinterAddress
import dev.urfprint.core.ipp.PrinterCaps
import dev.urfprint.core.ipp.PrinterStatus
import dev.urfprint.core.ipp.PwgMedia
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink

/** The printer answered, but refused the request. */
class IppException(val response: IppResponse) : IOException("Printer said: ${response.statusName}") {
    /** Temporary condition: the same request can succeed later. */
    val isBusy: Boolean get() = response.statusCode in setOf(0x0502, 0x0505, 0x0506, 0x0507)
}

/** Minimal IPP-over-HTTP client built on the core codec. */
object IppClient {

    private val IPP = "application/ipp".toMediaType()
    private val requestIds = AtomicInteger(1)

    // No connection reuse: printers drop idle connections, and a print job must never be resent.
    private val http = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build()

    // Printers with little memory accept data only as fast as they print, and stop when the paper
    // runs out. It's up to the caller to decide when it has waited too long.
    private val printHttp = http.newBuilder()
        .readTimeout(0, TimeUnit.SECONDS)
        .writeTimeout(0, TimeUnit.SECONDS)
        .build()

    /**
     * Ask what the printer at [address] can do, and correct the address with what it says.
     *
     * Printers may answer questions on any path but print only on their own (`printer-uri-supported`),
     * so that one is used, provided that it answers. Throws if there's no IPP printer.
     */
    fun probe(address: PrinterAddress): Pair<PrinterAddress, PrinterCaps> {
        val caps = capabilities(address.uri)
        val ip = runCatching { InetAddress.getByName(address.authority.substringBeforeLast(':')).hostAddress }.getOrNull()
        val here = address.copy(uuid = caps.uuid, ip = ip)
        val own = caps.path ?: return here to caps
        if (own == address.path) return here.copy(guessedPath = false) to caps
        val there = here.withPath(own).copy(guessedPath = false)
        val ownCaps = runCatching { capabilities(there.uri) }.getOrNull()
        return if (ownCaps?.supportsUrf == true) there to ownCaps else here to caps
    }

    /** Get-Printer-Attributes. */
    private fun capabilities(uri: String): PrinterCaps {
        return PrinterCaps.from(request(uri) { IppRequests.getPrinterAttributes(uri, it, PrinterCaps.REQUESTED) })
    }

    /**
     * Print-Job with [copies] collated copies of [urf], a complete URF file of [pageCount] pages.
     * Copies are repeated in the document, because support for the IPP attribute varies.
     *
     * Returns the id of the job. It blocks as long as the printer does, unless the call given to
     * [onCall] is cancelled or has a timeout.
     */
    fun printJob(
        uri: String,
        jobName: String,
        media: PwgMedia?,
        options: MediaOptions = MediaOptions(),
        urf: File,
        pageCount: Int,
        copies: Int = 1,
        onCall: (Call) -> Unit = {},
        onProgress: (Float) -> Unit = {},
    ): Int? {
        val head = IppRequests.printJob(
            printerUri = uri,
            requestId = requestIds.getAndIncrement(),
            jobName = jobName,
            documentFormat = "image/urf",
            media = media,
            options = options,
        ).build() + UrfEncoder.fileHeader(pageCount * copies)
        val pagesLength = urf.length() - UrfFormat.FILE_HEADER_SIZE

        val body = object : RequestBody() {
            override fun contentType() = IPP

            // A known length avoids chunked encoding, which not every old printer supports.
            override fun contentLength() = head.size + pagesLength * copies
            override fun isOneShot() = true

            override fun writeTo(sink: BufferedSink) {
                sink.write(head)
                val buffer = ByteArray(64 * 1024)
                var sent = 0L
                repeat(copies) {
                    urf.inputStream().use { file ->
                        file.channel.position(UrfFormat.FILE_HEADER_SIZE.toLong())
                        while (true) {
                            val n = file.read(buffer)
                            if (n < 0) break
                            sink.write(buffer, 0, n)
                            sent += n
                            onProgress(sent.toFloat() / (pagesLength * copies))
                        }
                    }
                }
            }
        }
        val response = exchange(printHttp.newCall(post(uri, body)).also(onCall))
        return response.first("job-id")?.asInt()?.takeIf { it > 0 }
    }

    fun jobStatus(uri: String, jobId: Int): JobStatus =
        JobStatus.from(request(uri) { IppRequests.getJobAttributes(uri, it, jobId) }, jobId)

    fun printerStatus(uri: String): PrinterStatus =
        PrinterStatus.from(request(uri) { IppRequests.getPrinterAttributes(uri, it, PrinterStatus.REQUESTED) })

    fun cancelJob(uri: String, jobId: Int) {
        request(uri) { IppRequests.cancelJob(uri, it, jobId) }
    }

    /** Ids of the unfinished jobs sent by this app with this name, oldest first. */
    fun activeJobs(uri: String, jobName: String): List<Int> {
        val r = request(uri) { IppRequests.getJobs(uri, it) }
        val ids = r.ints("job-id")
        val names = r.strings("job-name")
        val users = r.strings("job-originating-user-name")
        if (names.size != ids.size || users.size != ids.size) return emptyList()
        return ids.filterIndexed { i, _ -> names[i] == jobName && users[i] == IppRequests.USER }.sorted()
    }

    private fun request(uri: String, build: (requestId: Int) -> IppRequest): IppResponse =
        exchange(http.newCall(post(uri, build(requestIds.getAndIncrement()).build().toRequestBody(IPP))))

    private fun post(ippUri: String, body: RequestBody) = Request.Builder()
        .url(ippUri.replaceFirst("ipp://", "http://"))
        .header("Accept", "application/ipp")
        .post(body)
        .build()

    private fun exchange(call: Call): IppResponse = call.execute().use { http ->
        if (!http.isSuccessful) throw IOException("HTTP error ${http.code}")
        val response = try {
            IppDecoder.parse(http.body!!.bytes())
        } catch (e: IllegalArgumentException) {
            throw IOException("Not an IPP response", e)
        }
        if (!response.isSuccess) throw IppException(response)
        response
    }
}
