package dev.urfprint.android

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity

/** Settings entry point; delegates to the printer list. */
class SettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(Intent(this, AddPrinterActivity::class.java))
        finish()
    }
}
