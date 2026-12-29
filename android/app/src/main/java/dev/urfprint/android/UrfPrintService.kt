package dev.urfprint.android

import android.print.PrintJobId
import android.printservice.PrintJob
import android.printservice.PrintService
import android.printservice.PrinterDiscoverySession
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/** Receives PDFs from the print framework, converts them to Apple Raster and sends them with IPP. */
class UrfPrintService : PrintService() {

    private class Running(val task: PrintTask, val job: Job)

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
        val task = PrintTask(this, scope, printJob, printer)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                // One job at a time per printer, in order.
                task.run(printerLocks.getOrPut(printer.address.endpoint) { Mutex() })
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {        // includes OutOfMemoryError
                ensureActive()              // aborting the connection also ends up here
                Log.w("UrfPrint", "print job failed", t)
                printJob.fail(t.message ?: t.javaClass.simpleName)
            } finally {
                running.remove(id)
            }
        }
        running[id] = Running(task, job)
        job.start()
    }

    override fun onRequestCancelPrintJob(printJob: PrintJob) {
        val cancelled = running[printJob.id]
        if (cancelled == null) {
            printJob.cancel()
            return
        }
        cancelled.job.cancel()
        cancelled.task.abort()
        val otherJobs = running.values.filter { it !== cancelled }.mapNotNull { it.task.jobId }.toSet()
        scope.launch {
            // Android unbinds the service after the last job, so the printer comes first.
            cancelled.task.cancelOnPrinter(otherJobs)
            printJob.cancel()
        }
    }

    override fun onDestroy() {
        running.values.forEach { it.task.abort() }
        scope.cancel()
        super.onDestroy()
    }
}
