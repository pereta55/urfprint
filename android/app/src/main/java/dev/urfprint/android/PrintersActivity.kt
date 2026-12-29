package dev.urfprint.android

import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import dev.urfprint.core.ipp.PrinterAddress
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Add printers by address, and list the known ones with a test page button. */
class PrintersActivity : AppCompatActivity() {

    private val scope = MainScope()
    private lateinit var store: PrinterStore
    private lateinit var status: TextView
    private lateinit var list: LinearLayout
    private val pad by lazy { (16 * resources.displayMetrics.density).toInt() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = PrinterStore(this)

        val input = EditText(this).apply {
            hint = getString(R.string.add_printer_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_DONE
            setOnEditorActionListener { v, _, _ -> addPrinter(v.text.toString()); false }
        }
        val addButton = Button(this).apply {
            setText(R.string.add)
            setOnClickListener { addPrinter(input.text.toString()) }
        }
        status = TextView(this)
        list = column()
        val root = column().apply {
            setPadding(pad, pad, pad, pad)
            listOf(input, addButton, status, list).forEach(::addView)
        }
        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true         // edge-to-edge is mandatory since Android 15
            addView(root)
        })
    }

    override fun onResume() {
        super.onResume()
        refresh()                            // printing adds the printers it finds
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    /** Accepts `host`, `host:port`, `host/path` and full `ipp://` addresses. */
    private fun addPrinter(text: String) {
        val spec = text.trim().removePrefix("http://").removePrefix("ipp://")
        if (spec.isEmpty()) return
        val parsed = Uri.parse("ipp://$spec")
        val host = parsed.host
        if (host.isNullOrEmpty() || spec.any { it.isWhitespace() }) {
            status.setText(R.string.invalid_address)
            return
        }
        val authority = "$host:${if (parsed.port > 0) parsed.port else 631}"
        val path = parsed.path.orEmpty().trimStart('/')
        val candidates = if (path.isNotEmpty()) listOf(path) else COMMON_PATHS

        // The keyboard would cover the result.
        currentFocus?.let { getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(it.windowToken, 0) }
        status.text = getString(R.string.probing, authority)
        scope.launch {
            var error: Throwable? = null
            var noUrf = false
            for (candidate in candidates) {
                val address = PrinterAddress("ipp://$authority/$candidate", guessedPath = path.isEmpty())
                val (real, caps) = withContext(Dispatchers.IO) { runCatching { IppClient.probe(address) } }
                    .onFailure { if (error == null || it is IppException) error = it }
                    .getOrNull() ?: continue
                if (!caps.supportsUrf) {
                    noUrf = true
                    continue
                }
                val printer = store.upsert(Printer("manual:${real.uri}", real, host, manual = true, caps))
                status.text = getString(R.string.added, printer.name)
                refresh()
                return@launch
            }
            status.text =
                if (noUrf) getString(R.string.no_urf, authority)
                else getString(R.string.not_found, authority, error?.message)
        }
    }

    private fun refresh() {
        list.removeAllViews()
        val printers = store.all()
        if (printers.isEmpty()) list.addView(TextView(this).apply { setText(R.string.no_printers) })
        for (printer in printers) {
            list.addView(column().apply {
                setPadding(0, pad, 0, 0)
                addView(TextView(context).apply { text = printer.name; textSize = 18f })
                addView(TextView(context).apply { text = printer.uri })
                addView(LinearLayout(context).apply {
                    addView(Button(context).apply {
                        setText(R.string.test_page)
                        setOnClickListener { printTestPage(printer, this) }
                    })
                    addView(Button(context).apply {
                        setText(R.string.remove)
                        setOnClickListener { store.remove(printer.id); refresh() }
                    })
                })
            })
        }
    }

    private fun printTestPage(printer: Printer, button: Button) {
        button.isEnabled = false
        status.text = getString(R.string.test_sending, printer.name)
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val media = printer.media.first()
                    val urf = File.createTempFile("test", ".urf", cacheDir)
                    try {
                        val sheet = Rasterizer.Sheet.of(media.widthMils, media.heightMils, printer.dpi)
                        TestPage.write(urf, sheet, printer.color)
                        IppClient.printJob(
                            printer.uri, "URF test page", media, urf = urf, pageCount = 1,
                            onCall = { it.timeout().timeout(2, TimeUnit.MINUTES) },
                        )
                    } finally {
                        urf.delete()
                    }
                }
            }
            button.isEnabled = true
            status.text = result.fold(
                { getString(R.string.test_sent, printer.name) },
                { getString(R.string.test_failed, it.message) },
            )
        }
    }

    private companion object {
        val COMMON_PATHS = listOf("ipp/print", "ipp/printer", "Epson_IPP_Printer", "")
    }
}
