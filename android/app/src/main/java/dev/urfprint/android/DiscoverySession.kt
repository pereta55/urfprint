package dev.urfprint.android

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.print.PrinterId
import android.printservice.PrintService
import android.printservice.PrinterDiscoverySession
import android.util.Log
import java.net.Inet4Address
import java.net.InetAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Offers the saved printers and the ones found with mDNS. Everything runs on the main thread. */
class DiscoverySession(private val service: PrintService) : PrinterDiscoverySession() {

    private val scope = MainScope()
    private val store = PrinterStore(service)
    private val nsd = service.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val multicastLock =
        (service.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
            .createMulticastLock(TAG).apply { setReferenceCounted(false) }

    private var discovery: NsdManager.DiscoveryListener? = null

    // NsdManager refuses to resolve more than one service at a time on older Android versions.
    private val toResolve = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    override fun onStartPrinterDiscovery(priorityList: List<PrinterId>) {
        show(store.all().filter { it.manual })
        if (discovery != null) return
        val listener = Discovery()
        discovery = listener
        multicastLock.acquire()
        runCatching { nsd.discoverServices("_ipp._tcp", NsdManager.PROTOCOL_DNS_SD, listener) }
            .onFailure { Log.w(TAG, "mDNS discovery failed", it); discovery = null }
    }

    override fun onStopPrinterDiscovery() {
        multicastLock.release()
        toResolve.clear()
        discovery?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        discovery = null
    }

    override fun onValidatePrinters(printerIds: List<PrinterId>) {
        show(printerIds.mapNotNull { store.byId(it.localId) })
    }

    /** The user selected the printer: check that it's there, and refresh what it can do. */
    override fun onStartPrinterStateTracking(printerId: PrinterId) {
        val printer = store.byId(printerId.localId) ?: return
        show(listOf(printer))
        scope.launch {
            val fresh = probe(printer.id, printer.uri, printer.name, printer.manual)
            // It may have been removed in the meantime.
            if (fresh != null && store.byId(printer.id) != null) store.upsert(fresh)
            show(listOf(fresh ?: printer), available = fresh != null)
        }
    }

    override fun onStopPrinterStateTracking(printerId: PrinterId) {}

    override fun onDestroy() {
        onStopPrinterDiscovery()
        scope.cancel()
    }

    private fun show(printers: List<Printer>, available: Boolean = true) {
        if (isDestroyed || printers.isEmpty()) return
        addPrinters(printers.map { PrintInfo.of(it, service.generatePrinterId(it.id), available) })
    }

    private suspend fun probe(id: String, uri: String, name: String, manual: Boolean): Printer? =
        withContext(Dispatchers.IO) {
            runCatching { IppClient.capabilities(uri) }
                .onFailure { Log.w(TAG, "no answer from $uri", it) }
                .getOrNull()
        }?.takeIf { it.supportsUrf }?.let { Printer(id, uri, name, manual, it) }

    // ---------------------------------------------------------------- mDNS

    private inner class Discovery : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(type: String) {}
        override fun onDiscoveryStopped(type: String) {}
        override fun onServiceLost(info: NsdServiceInfo) {}      // state tracking notices

        override fun onStartDiscoveryFailed(type: String, code: Int) {
            Log.w(TAG, "mDNS discovery failed: $code")
        }

        override fun onStopDiscoveryFailed(type: String, code: Int) {
            Log.w(TAG, "stopping mDNS discovery failed: $code")
        }

        // Callbacks arrive on a thread of NsdManager.
        override fun onServiceFound(info: NsdServiceInfo) {
            scope.launch {
                toResolve.addLast(info)
                resolveNext()
            }
        }
    }

    @Suppress("DEPRECATION")     // the replacement needs API 34
    private fun resolveNext() {
        if (resolving) return
        val info = toResolve.removeFirstOrNull() ?: return
        resolving = true
        nsd.resolveService(info, object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, code: Int) = done {
                Log.w(TAG, "can't resolve ${info.serviceName}: $code")
            }

            override fun onServiceResolved(info: NsdServiceInfo) = done { found(info) }

            private fun done(block: () -> Unit) {
                scope.launch {
                    resolving = false
                    block()
                    resolveNext()
                }
            }
        })
    }

    private fun found(info: NsdServiceInfo) {
        val host = address(info) ?: return
        val path = info.attributes["rp"]?.toString(Charsets.UTF_8)?.trimStart('/') ?: "ipp/print"
        val uri = "ipp://$host:${info.port}/$path"
        if (store.all().any { it.manual && it.uri == uri }) return
        scope.launch {
            val printer = probe("mdns:${info.serviceName}", uri, info.serviceName, manual = false) ?: return@launch
            store.upsert(printer)
            show(listOf(printer))
        }
    }

    /** IPv4 if there is one. Link-local IPv6 addresses don't work in URLs. */
    @Suppress("DEPRECATION")
    private fun address(info: NsdServiceInfo): String? {
        val all: List<InetAddress> =
            if (Build.VERSION.SDK_INT >= 34) info.hostAddresses else listOfNotNull(info.host)
        all.firstOrNull { it is Inet4Address }?.let { return it.hostAddress }
        return all.firstOrNull { !it.isLinkLocalAddress }?.hostAddress?.let { "[${it.substringBefore('%')}]" }
    }

    private companion object {
        const val TAG = "UrfPrint"
    }
}
