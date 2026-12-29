package dev.urfprint.android

import android.os.ParcelFileDescriptor
import android.print.PrintAttributes
import android.print.PrintJobId
import android.printservice.PrintJob
import android.printservice.PrintService
import android.printservice.PrinterDiscoverySession
import android.util.Log
import dev.urfprint.core.RasterImage
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call

/**
 * Receives PDFs from the print framework, converts them to Apple Raster and sends them with IPP.
 *
 * The framework's objects ([PrintJob], discovery sessions, ...) throw if they are used outside the
 * main thread, so everything here runs on it except the blocks in [Dispatchers.IO].
 */
class UrfPrintService : PrintService() {

    private class Running(val job: Job) {
        @Volatile var call: Call? = null
    }

    private val scope = MainScope()
    private val running = HashMap<PrintJobId, Running>()
    private val printerLocks = HashMap<String, Mutex>()
    private val store by lazy { PrinterStore(this) }

    override fun onCreatePrinterDiscoverySession(): PrinterDiscoverySession = DiscoverySession(this)

    override fun onPrintJobQueued(printJob: PrintJob) {
        val printer = printJob.info.printerId?.let { store.byId(it.localId) }
        if (printer == null) {
            printJob.fail(getString(R.string.printer_removed))
            return
        }
        val id = printJob.id
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                // One job at a time per printer, in order.
                printerLocks.getOrPut(printer.address.endpoint) { Mutex() }.withLock { print(printJob, printer) }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {        // includes OutOfMemoryError
                ensureActive()              // aborting the connection also ends up here
                Log.w(TAG, "print job failed", t)
                printJob.fail(t.message ?: t.javaClass.simpleName)
            } finally {
                running.remove(id)
            }
        }
        running[id] = Running(job)
        job.start()
    }

    override fun onRequestCancelPrintJob(printJob: PrintJob) {
        running[printJob.id]?.let {
            it.job.cancel()
            it.call?.cancel()
        }
        printJob.cancel()
    }

    private suspend fun print(printJob: PrintJob, printer: Printer) {
        if (!printJob.start()) return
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
        val data = printJob.document.data ?: error("The document is empty")
        val current = running[printJob.id]

        val pdf = File.createTempFile("job", ".pdf", cacheDir)
        val urf = File.createTempFile("job", ".urf", cacheDir)
        try {
            val pages = withContext(Dispatchers.IO) {
                ParcelFileDescriptor.AutoCloseInputStream(data).use { input ->
                    pdf.outputStream().use { input.copyTo(it) }
                }
                Rasterizer.pdfToUrf(
                    pdf, urf, sheet, mode,
                    beforeBand = { ensureActive() },
                    onPage = { done, total -> progress(printJob, done * 0.5f / total) },
                )
            }
            Log.i(TAG, "sending $pages page(s), ${urf.length()} bytes to ${printer.uri}")
            sendWhenReady(printJob) {
                withContext(Dispatchers.IO) {
                    var reported = 0
                    IppClient.printJob(
                        uri = printer.uri,
                        jobName = info.label.take(60),
                        media = media?.keyword,
                        urf = urf,
                        pageCount = pages,
                        copies = info.copies.coerceAtLeast(1),
                        onCall = { call ->
                            current?.call = call
                            ensureActive()
                        },
                        onProgress = { sent ->
                            val percent = (sent * 100).toInt()
                            if (percent > reported) {
                                reported = percent
                                progress(printJob, 0.5f + sent * 0.5f)
                                if (percent == 100) status(printJob, R.string.waiting_for_printer)
                            }
                        },
                    )
                }
            }
            printJob.complete()
        } finally {
            pdf.delete()
            urf.delete()
        }
    }

    /** Old printers take one job at a time and refuse others: keep trying for a while. */
    private suspend fun sendWhenReady(printJob: PrintJob, send: suspend () -> Unit) {
        repeat(BUSY_RETRIES) {
            try {
                return send()
            } catch (e: IppException) {
                if (!e.isBusy) throw e
            }
            printJob.block(getString(R.string.printer_busy))
            delay(BUSY_DELAY_MS)
            printJob.start()
        }
        send()
    }

    private fun progress(printJob: PrintJob, value: Float) {
        scope.launch { if (printJob.isStarted) printJob.setProgress(value.coerceIn(0f, 1f)) }
    }

    private fun status(printJob: PrintJob, text: Int) {
        scope.launch { if (printJob.isStarted) printJob.setStatus(getString(text)) }
    }

    override fun onDestroy() {
        running.values.forEach { it.call?.cancel() }
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "UrfPrint"
        const val BUSY_RETRIES = 30
        const val BUSY_DELAY_MS = 10_000L
    }
}
