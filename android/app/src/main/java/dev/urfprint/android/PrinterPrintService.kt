package dev.urfprint.android

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.ParcelFileDescriptor
import android.print.PrinterId
import android.print.PrintJob
import android.print.PrintService
import android.util.Log
import dev.urfprint.core.UrfEncoder
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Android Print Service plugin. Receives a PDF from the print framework, rasterizes it with
 * `PdfRenderer`, encodes it to Apple Raster (`image/urf`) and submits it with IPP `Print-Job`.
 */
class PrinterPrintService : PrintService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var store: PrinterStore
    private val client = IppClient()
    private val requestIds = AtomicInteger(1)
    private val ids = ConcurrentHashMap<String, PrinterId>()

    override fun onCreate() {
        super.onCreate()
        store = PrinterStore(this)
    }

    override fun onPrintJobQueued(job: PrintJob) {
        val printer = store.byId(job.info.printerId.localId)
        if (printer == null) {
            job.fail("Printer is no longer configured")
            return
        }
        scope.launch {
            try {
                runJob(job, printer)
            } catch (t: Throwable) {
                Log.w(TAG, "job failed", t)
                job.fail(t.message ?: t.javaClass.simpleName)
            }
        }
    }

    override fun onRequestCancelPrintJob(job: PrintJob) {
        job.cancel()
    }

    private fun runJob(job: PrintJob, printer: Printer) {
        job.start()
        val tmp = File(cacheDir, "job-${job.id}.pdf")
        ParcelFileDescriptor.AutoCloseInputStream(job.document.data).use { input ->
            tmp.outputStream().use { output -> input.copyTo(output) }
        }
        try {
            val pageCount = countPdfPages(tmp)
            val dpi = printer.preferredDpi
            val gray = !printer.color
            val media = Capabilities.ippMedia(job.attributes.mediaSize)
            check(printer.supportsUrf) { "printer does not advertise image/urf" }

            var done = 0
            val response = client.printJob(
                uri = printer.uri,
                requestId = requestIds.getAndIncrement(),
                jobName = job.info.label?.toString() ?: "Android print",
                documentFormat = "image/urf",
                media = media,
                copies = 1, // TODO: copies are not exposed on PrintJobInfo
                writeDocument = { out ->
                    val encoder = UrfEncoder(out)
                    encoder.start(pageCount)
                    Rasterizer.renderPdf(tmp, dpi, gray) { _, image ->
                        if (job.isCancelled) error("cancelled")
                        encoder.writePage(image, dpi)
                        done++
                        job.setProgress(done * 100 / pageCount)
                    }
                    encoder.finish()
                },
            )
            if (!response.isSuccess) error("IPP ${response.statusName}")
            job.complete()
        } finally {
            tmp.delete()
        }
    }

    private fun countPdfPages(pdf: File): Int =
        ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            android.graphics.pdf.PdfRenderer(pfd).use { it.pageCount }
        }

    // ------------------------------------------------------------------ discovery

    override fun onCreatePrinterDiscoverySession(): PrinterDiscoverySession {
        val service = this
        val session = object : PrinterDiscoverySession() {
            private val nsd: NsdManager = getSystemService(Context.NSD_SERVICE) as NsdManager
            private var discovering = false

            private val discoveryListener = object : NsdManager.DiscoveryListener {
                override fun onStartDiscoveryFailed(type: String, code: Int) {
                    Log.w(TAG, "mDNS start failed $type $code")
                }

                override fun onStopDiscoveryFailed(type: String, code: Int) {
                    Log.w(TAG, "mDNS stop failed $type $code")
                }

                override fun onDiscoveryStarted(type: String) {
                    discovering = true
                }

                override fun onDiscoveryStopped(type: String) {
                    discovering = false
                }

                override fun onServiceFound(info: NsdServiceInfo) {
                    resolve(info)
                }

                override fun onServiceLost(info: NsdServiceInfo) {
                    // keep the printer; the next state query will refresh it
                }
            }

            private fun resolve(info: NsdServiceInfo) {
                val listener = object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                        Log.w(TAG, "resolve failed ${serviceInfo.serviceName} $errorCode")
                    }

                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        val rp = resolved.attributes["rp"]?.toString(Charsets.UTF_8)?.trimStart('/')
                        val path = rp ?: "ipp/print"
                        val host = resolved.host?.hostAddress ?: return
                        val uri = "ipp://$host:${resolved.port}/$path"
                        val id = "mdns:${resolved.serviceName}"
                        ids[id] = generatePrinterId(id)
                        scope.launch {
                            runCatching {
                                val printer = Capabilities.probe(client, id, resolved.serviceName, uri)
                                store.upsert(printer)
                                post {
                                    addPrinters(listOf(toPrinterInfo(printer)))
                                }
                            }.onFailure { Log.w(TAG, "probe failed for $uri", it) }
                        }
                    }
                }
                nsd.resolveService(info, listener)
            }

            private fun addSaved() {
                val saved = store.all()
                if (saved.isEmpty()) return
                saved.forEach { ids[it.id] = generatePrinterId(it.id) }
                addPrinters(saved.map { toPrinterInfo(it) })
            }

            override fun onStartPrinterDiscovery(priorityList: MutableList<PrinterId>?) {
                addSaved()
                if (!discovering) {
                    runCatching { nsd.discoverServices("_ipp._tcp", NsdManager.PROTOCOL_DNS_SD, discoveryListener) }
                        .onFailure { Log.w(TAG, "discoverServices failed", it) }
                }
            }

            override fun onStopPrinterDiscovery() {
                if (discovering) runCatching { nsd.stopServiceDiscovery(discoveryListener) }
            }

            override fun onValidatePrinters(printerIds: MutableList<PrinterId>?) {
                addSaved()
            }

            override fun onStartPrinterStateTracking(printerId: PrinterId) {
                val printer = store.byId(printerId.localId) ?: return
                scope.launch {
                    runCatching {
                        val refreshed = Capabilities.probe(client, printer.id, printer.name, printer.uri)
                        store.upsert(refreshed)
                        post { addPrinters(listOf(toPrinterInfo(refreshed))) }
                    }
                }
            }

            override fun onStopPrinterStateTracking(printerId: PrinterId) {}

            override fun onDestroy() {
                onStopPrinterDiscovery()
            }
        }
        return session
    }

    private fun toPrinterInfo(printer: Printer) =
        android.print.PrinterInfo.Builder(
            ids.getOrPut(printer.id) { generatePrinterId(printer.id) },
            printer.name,
            android.print.PrinterInfo.STATUS_IDLE,
        )
            .setDescription(printer.uri)
            .apply { if (printer.location != null) setLocation(printer.location) }
            .build()

    /** Run a block on the main thread (used by NsdManager callbacks). */
    private fun post(block: () -> Unit) {
        android.os.Handler(android.os.Looper.getMainLooper()).post(block)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "UrfPrint"
    }
}
