package dev.urfprint.android

import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.util.concurrent.Executors

/** Add printers by host/IP and list the saved ones (with a test-page button). */
class AddPrinterActivity : AppCompatActivity() {

    private lateinit var store: PrinterStore
    private lateinit var input: EditText
    private lateinit var list: LinearLayout
    private val io = Executors.newSingleThreadExecutor()
    private val client = IppClient()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = PrinterStore(this)

        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        input = EditText(this).apply { hint = getString(R.string.add_printer_hint) }
        val add = Button(this).apply { text = getString(R.string.add) }
        val status = TextView(this)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        root.addView(input)
        root.addView(add)
        root.addView(status)
        root.addView(list)
        setContentView(root)

        add.setOnClickListener {
            val spec = input.text.toString().trim()
            if (spec.isNotEmpty()) {
                status.text = "Probing $spec ..."
                addPrinter(spec, status)
            }
        }
        refresh()
    }

    private fun addPrinter(spec: String, status: TextView) {
        io.execute {
            val host = spec.substringBefore('/')
            val path = spec.substringAfter('/', "").takeIf { it.isNotEmpty() }
            val candidates = if (path != null) {
                listOf("ipp://$host:631/${path.trimStart('/')}")
            } else {
                listOf(
                    "ipp://$host:631/ipp/print",
                    "ipp://$host:631/ipp/printer",
                    "ipp://$host:631/$host",
                    "ipp://$host:631/",
                )
            }
            var saved: Printer? = null
            for (uri in candidates) {
                val probed = runCatching {
                    Capabilities.probe(client, idFor(uri), host, uri)
                }.getOrNull()
                if (probed != null) {
                    saved = probed
                    break
                }
            }
            runOnUiThread {
                if (saved == null) {
                    status.text = "No IPP printer answered at $spec"
                } else {
                    store.upsert(saved)
                    status.text = "Added ${saved.name}"
                    refresh()
                }
            }
        }
    }

    private fun idFor(uri: String) = "manual:$uri"

    private fun refresh() {
        list.removeAllViews()
        val saved = store.all()
        if (saved.isEmpty()) {
            list.addView(TextView(this).apply { text = "No printers yet. mDNS discovery is also enabled." })
            return
        }
        for (printer in saved) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            row.addView(TextView(this).apply { text = printer.name })
            row.addView(TextView(this).apply { text = printer.uri })
            val buttons = LinearLayout(this)
            buttons.addView(Button(this).apply {
                text = getString(R.string.test_page)
                setOnClickListener { printTestPage(printer) }
            })
            buttons.addView(Button(this).apply {
                text = getString(R.string.remove)
                setOnClickListener { store.remove(printer.id); refresh() }
            })
            row.addView(buttons)
            list.addView(row)
        }
    }

    private fun printTestPage(printer: Printer) {
        io.execute {
            runCatching {
                val dpi = printer.preferredDpi
                val gray = !printer.color
                val image = TestPage.build(gray, dpi)
                client.printJob(
                    uri = printer.uri,
                    requestId = 9999,
                    jobName = "URF test page",
                    documentFormat = "image/urf",
                    media = Capabilities.ippMedia(null),
                    copies = 1,
                ) { out ->
                    val enc = dev.urfprint.core.UrfEncoder(out)
                    enc.start(1)
                    enc.writePage(image, dpi)
                    enc.finish()
                }
            }.onFailure { e ->
                runOnUiThread {
                    android.widget.Toast.makeText(
                        this, "Test page failed: ${e.message}", android.widget.Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
    }
}
