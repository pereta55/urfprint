package dev.urfprint.android

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.print.PrintJobInfo
import android.printservice.PrintService
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/** "More options" of the print dialog: what this printer offers and Android has no setting for. */
class OptionsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")         // the replacement needs API 33
        val info = intent.getParcelableExtra<PrintJobInfo>(PrintService.EXTRA_PRINT_JOB_INFO)
        if (info == null) {
            finish()
            return
        }
        val printer = info.printerId?.let { PrinterStore(this).byId(it.localId) }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, pad / 2)
        }
        setContentView(ScrollView(this).apply { addView(root) })

        val types = printer?.run { mediaTypes + urfMediaTypes }.orEmpty().distinct()
        val group = RadioGroup(this)
        if (types.size > 1) {
            val current = info.option(PrintTask.OPTION_MEDIA_TYPE)
            root.addView(TextView(this).apply { setText(R.string.paper_type) })
            root.addView(group)
            for (type in listOf(null) + types) {
                val button = RadioButton(this).apply {
                    id = View.generateViewId()
                    text = PrintInfo.paperName(context, type)
                    tag = type
                }
                group.addView(button)
                if (type == current || type == null) group.check(button.id)
            }
        }
        val borderless = CheckBox(this).apply {
            setText(R.string.borderless)
            isChecked = info.option(PrintTask.OPTION_BORDERLESS) == "true"
        }
        if (printer?.borderless == true) root.addView(borderless)
        if (root.childCount == 0) root.addView(TextView(this).apply { setText(R.string.no_options) })

        root.addView(Button(this).apply {
            setText(android.R.string.ok)
            setOnClickListener {
                val type = group.findViewById<View>(group.checkedRadioButtonId)?.tag as String?
                val result = PrintJobInfo.Builder(info).run {
                    putAdvancedOption(PrintTask.OPTION_MEDIA_TYPE, type.orEmpty())
                    putAdvancedOption(PrintTask.OPTION_BORDERLESS, borderless.isChecked.toString())
                    build()
                }
                setResult(RESULT_OK, Intent().putExtra(PrintService.EXTRA_PRINT_JOB_INFO, result))
                finish()
            }
        })
    }

    /** The previous choice. Android 7 can't tell: the screen starts with the defaults. */
    private fun PrintJobInfo.option(key: String): String? =
        if (Build.VERSION.SDK_INT >= 26) getAdvancedStringOption(key) else null
}
