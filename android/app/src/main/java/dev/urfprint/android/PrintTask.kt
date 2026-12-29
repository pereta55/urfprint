package dev.urfprint.android

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.print.PrintAttributes
import android.printservice.PrintJob
import android.printservice.PrintService
import android.util.Log
import dev.urfprint.core.RasterImage
import dev.urfprint.core.UrfFormat
import dev.urfprint.core.ipp.JobStatus
import dev.urfprint.core.ipp.MediaOptions
import dev.urfprint.core.ipp.PrinterStatus
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call

/**
 * One print job, from Android's queue to the last page on paper.
 *
 * It runs on the main thread, which the methods of [PrintJob] require, except for the blocks in
 * [Dispatchers.IO].
 */
class PrintTask(
    private val service: PrintService,
    /** For updates that come from other threads. */
    private val scope: CoroutineScope,
    private val printJob: PrintJob,
    private val printer: Printer,
) {
    private val name = printJob.info.label.take(60)

    @Volatile private var call: Call? = null
    @Volatile private var sent = 0f

    /** Id of the job on the printer, once it has accepted it. */
    var jobId: Int? = null
        private set

    /** What Android shows as the reason why the job is blocked. */
    private var blockedBy: String? = null
    private var problemPolls = 0

    /** [lock] is held until the printer has the whole job. */
    suspend fun run(lock: Mutex) {
        if (!printJob.start()) return
        val pages = lock.withLock { renderAndSend() }
        if (jobId != null) followUntilPrinted(pages)
        unblock()
        printJob.complete()
    }

    // ---------------------------------------------------------------- sending

    private suspend fun renderAndSend(): Int {
        val info = printJob.info
        val attributes = info.attributes
        val size = attributes.mediaSize ?: PrintAttributes.MediaSize.ISO_A4
        val media = PrintInfo.media(printer, size)
        val sheet = Rasterizer.Sheet.of(
            media?.widthMils ?: size.widthMils, media?.heightMils ?: size.heightMils, printer.dpi,
        )
        val wantsColor = attributes.colorMode != PrintAttributes.COLOR_MODE_MONOCHROME
        val mode =
            if (printer.color && (wantsColor || !printer.gray)) RasterImage.Mode.RGB24 else RasterImage.Mode.GRAY8
        // The user may have changed printer after choosing the options.
        val type = printJob.getAdvancedStringOption(OPTION_MEDIA_TYPE)
        val borderless = printer.borderless && printJob.getAdvancedStringOption(OPTION_BORDERLESS) == "true"
        val copies = info.copies.coerceAtLeast(1)
        val data = printJob.document.data ?: error("The document is empty")

        val pdf = File.createTempFile("job", ".pdf", service.cacheDir)
        val urf = File.createTempFile("job", ".urf", service.cacheDir)
        try {
            val pages = withContext(Dispatchers.IO) {
                ParcelFileDescriptor.AutoCloseInputStream(data).use { input ->
                    pdf.outputStream().use { input.copyTo(it) }
                }
                Rasterizer.pdfToUrf(
                    pdf, urf, sheet, mode,
                    mediaType = if (type in printer.urfMediaTypes) UrfFormat.MEDIA_TYPES.indexOf(type) else 0,
                    zoom = if (borderless) sheet.zoomWithoutMargins(printer.marginMils) else 1f,
                    beforeBand = { ensureActive() },
                    onPage = { done, total -> progress(RENDERED * done / total) },
                )
            }
            Log.i(TAG, "sending $pages page(s), ${urf.length()} bytes to ${printer.uri}")
            jobId = sendWhenReady {
                withContext(Dispatchers.IO) {
                    IppClient.printJob(
                        uri = printer.uri,
                        jobName = name,
                        media = media,
                        options = MediaOptions(type.takeIf { it in printer.mediaTypes }, borderless),
                        urf = urf,
                        pageCount = pages,
                        copies = copies,
                        onCall = {
                            call = it
                            ensureActive()
                        },
                        onProgress = {
                            if (it - sent >= 0.01f || it == 1f) {
                                sent = it
                                progress(RENDERED + (SENT - RENDERED) * it)
                            }
                        },
                    )
                }
            }
            Log.i(TAG, "accepted as job $jobId")
            return pages * copies
        } finally {
            pdf.delete()
            urf.delete()
        }
    }

    /** Old printers take one job at a time and refuse others: keep trying for a while. */
    private suspend fun sendWhenReady(send: suspend () -> Int?): Int? {
        repeat(BUSY_RETRIES) {
            try {
                return watched(send)
            } catch (e: IppException) {
                if (!e.isBusy) throw e
            }
            block(service.getString(R.string.printer_busy))
            delay(BUSY_DELAY_MS)
            unblock()
        }
        return watched(send)
    }

    /**
     * Run [send], and when it makes no progress ask the printer why. If there's a reason, like
     * missing paper, wait for as long as it takes. If there's none, give up after a while (of
     * uptime: while the phone sleeps nothing can be sent).
     */
    private suspend fun watched(send: suspend () -> Int?): Int? = coroutineScope {
        var gaveUp = false
        sent = 0f
        val watcher = launch {
            var progress = 0f
            var since = SystemClock.uptimeMillis()
            while (true) {
                delay(POLL_MS)
                if (sent != progress) {
                    progress = sent
                    since = SystemClock.uptimeMillis()
                    unblock()
                    continue
                }
                // Don't bother the printer with questions while all is well.
                if (SystemClock.uptimeMillis() - since < QUIET_MS) continue
                val status = printerStatus()
                report(status)
                if (status != null && (blockedBy != null || status.state == PrinterStatus.State.PROCESSING)) {
                    since = SystemClock.uptimeMillis() - QUIET_MS
                } else if (SystemClock.uptimeMillis() - since > GIVE_UP_MS) {
                    gaveUp = true
                    call?.cancel()
                }
            }
        }
        try {
            send()
        } catch (e: IOException) {
            if (gaveUp) throw IOException(service.getString(R.string.not_responding), e)
            throw e
        } finally {
            watcher.cancel()
        }
    }

    // ---------------------------------------------------------------- printing

    /**
     * Returns when the job is printed, or when there's no way to know more. Throws if it failed.
     *
     * The phone may sleep or change network meanwhile. So silence is measured in real time, but
     * believed only after some attempts, because the first ones after waking up can fail.
     */
    private suspend fun followUntilPrinted(pages: Int) {
        val id = jobId ?: return
        var lastAnswer = SystemClock.elapsedRealtime()
        var failures = 0
        var idleSince: Long? = null
        while (true) {
            val job = withContext(Dispatchers.IO) { jobStatus(id) }
            val now = SystemClock.elapsedRealtime()
            if (job == null) {
                failures++
                val silence = now - lastAnswer
                if (failures >= MIN_FAILURES && silence > UNTRACKED_MS) {
                    // The printer has the job, so it isn't a failure, unless it was waiting for
                    // something: then the user may be out buying paper, with the phone.
                    if (blockedBy == null) return Unit.also { Log.w(TAG, "lost track of job $id") }
                    if (silence > LOST_MS) throw IOException(service.getString(R.string.not_responding))
                    block(service.getString(R.string.not_responding))
                }
            } else {
                lastAnswer = now
                failures = 0
                when (job.state) {
                    JobStatus.State.COMPLETED, JobStatus.State.GONE -> return
                    JobStatus.State.CANCELED -> throw IOException(service.getString(R.string.canceled_by_printer))
                    JobStatus.State.ABORTED ->
                        throw IOException(service.getString(R.string.aborted_by_printer, job.reasons.joinToString()))
                    JobStatus.State.ACTIVE, JobStatus.State.STOPPED -> Unit
                }
                val status = printerStatus()
                report(status, jobStopped = job.state == JobStatus.State.STOPPED)
                if (blockedBy == null) showPage(job.pagesPrinted, pages, status)
                // Some printers never update the state of their jobs.
                val idle = blockedBy == null && status?.state == PrinterStatus.State.IDLE && status.problems.isEmpty()
                idleSince = if (idle) idleSince ?: now else null
                if (idleSince != null && now - idleSince > IDLE_MS) return Unit.also { Log.w(TAG, "job $id never finished") }
            }
            delay(if (now - lastAnswer > GIVE_UP_MS) SLOW_POLL_MS else POLL_MS)
        }
    }

    private fun showPage(printed: Int?, pages: Int, status: PrinterStatus?) {
        if (printed != null && printed < pages && status?.state == PrinterStatus.State.PROCESSING) {
            printJob.setStatus(service.getString(R.string.printing_page, printed + 1, pages))
        } else {
            printJob.setStatus(service.getString(R.string.sent))
        }
        printJob.setProgress((SENT + (1 - SENT) * (printed ?: 0) / pages).coerceIn(0f, 1f))
    }

    /** Null if the printer doesn't answer. */
    private fun jobStatus(id: Int): JobStatus? = try {
        IppClient.jobStatus(printer.uri, id)
    } catch (e: IppException) {
        // Unknown job, or it can't be asked about.
        if (e.isBusy) null else JobStatus(JobStatus.State.GONE, emptyList(), null)
    } catch (e: IOException) {
        null
    }

    private suspend fun printerStatus(): PrinterStatus? = withContext(Dispatchers.IO) {
        runCatching { IppClient.printerStatus(printer.uri) }.getOrNull()
    }

    // ---------------------------------------------------------------- what Android shows

    private fun report(status: PrinterStatus?, jobStopped: Boolean = false) {
        if (status == null) return
        problemPolls = if (status.problems.isEmpty()) 0 else problemPolls + 1
        // A problem doesn't always stop the printer: an empty tray doesn't matter if there's another.
        val stopped = jobStopped || status.state == PrinterStatus.State.STOPPED || problemPolls >= PROBLEM_POLLS
        if (stopped) block(PrintInfo.describeProblems(service, status)) else unblock()
    }

    private fun block(reason: String) {
        if (reason == blockedBy) return
        Log.i(TAG, "blocked: $reason")
        // Android ignores a new reason for a job that's already blocked.
        if (blockedBy == null) printJob.block(reason) else printJob.setStatus(reason)
        blockedBy = reason
    }

    private fun unblock() {
        if (blockedBy == null) return
        blockedBy = null
        problemPolls = 0
        printJob.start()
    }

    private fun progress(value: Float) {
        scope.launch { if (printJob.isStarted) printJob.setProgress(value.coerceIn(0f, 1f)) }
    }

    // ---------------------------------------------------------------- cancelling

    /** Abort the connection. Must be called before waiting for the task to end. */
    fun abort() {
        call?.cancel()
    }

    /**
     * Ask the printer to drop the job. If it hasn't told its id yet, find it by name, leaving out
     * [otherJobs] that may have the same one.
     */
    suspend fun cancelOnPrinter(otherJobs: Set<Int>) {
        if (call == null) return        // nothing was sent
        withContext(Dispatchers.IO) {
            runCatching {
                val id = jobId ?: IppClient.activeJobs(printer.uri, name).lastOrNull { it !in otherJobs }
                if (id != null) {
                    IppClient.cancelJob(printer.uri, id)
                    Log.i(TAG, "cancelled job $id")
                }
            }.onFailure { Log.w(TAG, "can't cancel on the printer", it) }
        }
    }

    companion object {
        const val OPTION_MEDIA_TYPE = "media-type"
        const val OPTION_BORDERLESS = "borderless"

        private const val TAG = "UrfPrint"

        // Share of the progress bar at the end of each phase; printing is the rest.
        private const val RENDERED = 0.3f
        private const val SENT = 0.6f

        private const val BUSY_RETRIES = 30
        private const val BUSY_DELAY_MS = 10_000L
        private const val POLL_MS = 3_000L
        private const val PROBLEM_POLLS = 3
        private const val QUIET_MS = 10_000L
        private const val IDLE_MS = 60_000L
        private const val GIVE_UP_MS = 120_000L
        private const val UNTRACKED_MS = 30_000L
        private const val MIN_FAILURES = 3
        private const val SLOW_POLL_MS = 30_000L
        private const val LOST_MS = 3_600_000L
    }
}
