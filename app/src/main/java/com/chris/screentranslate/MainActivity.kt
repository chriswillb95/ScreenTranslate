package com.chris.screentranslate

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.mlkit.nl.translate.TranslateLanguage

/** Setup screen: switch on the service, add the tile, pick languages. */
class MainActivity : AppCompatActivity() {

    private lateinit var serviceStatus: TextView
    private lateinit var btnAccessibility: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        serviceStatus = findViewById(R.id.serviceStatus)
        btnAccessibility = findViewById(R.id.btnAccessibility)

        btnAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        findViewById<Button>(R.id.btnAppInfo).setOnClickListener {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            )
        }
        findViewById<Button>(R.id.btnAddTile).setOnClickListener { requestTile() }

        setUpTargetSpinner()
        setUpScriptSpinner()
    }

    override fun onResume() {
        super.onResume()
        val enabled = isServiceEnabled()
        serviceStatus.text = if (enabled) "✅ Screen access is on" else "⚠️ Screen access is off"
        btnAccessibility.text = if (enabled) "Accessibility settings" else "Open accessibility settings"
    }

    private fun isServiceEnabled(): Boolean {
        if (TranslateAccessibilityService.instance != null) return true
        val me = ComponentName(this, TranslateAccessibilityService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return enabled.split(':').any { it.equals(me, ignoreCase = true) }
    }

    private fun requestTile() {
        if (Build.VERSION.SDK_INT < 33) {
            Toast.makeText(this, "Add it by hand: edit your Quick Settings and drag in “Translate screen”.", Toast.LENGTH_LONG).show()
            return
        }
        val sbm = getSystemService(StatusBarManager::class.java)
        sbm.requestAddTileService(
            ComponentName(this, TranslateTileService::class.java),
            getString(R.string.tile_label),
            Icon.createWithResource(this, R.drawable.ic_tile_translate),
            mainExecutor
        ) { result ->
            val msg = when (result) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "Tile added — pull down to use it"
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "The tile is already in your panel"
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> "Tile not added"
                else -> "Your phone didn't allow this — add it by hand from the edit (pencil) button"
            }
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        }
    }

    private fun setUpTargetSpinner() {
        val spinner = findViewById<Spinner>(R.id.spinnerTarget)
        val codes = TranslateLanguage.getAllLanguages().sortedBy { Langs.displayName(it) }
        val names = codes.map { Langs.displayName(it) }
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, names)
        spinner.setSelection(codes.indexOf(Prefs.targetLanguage(this)).coerceAtLeast(0))
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                Prefs.setTargetLanguage(this@MainActivity, codes[position])
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    private fun setUpScriptSpinner() {
        val spinner = findViewById<Spinner>(R.id.spinnerScript)
        val modes = ScriptMode.entries
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, modes.map { it.label })
        spinner.setSelection(modes.indexOf(Prefs.scriptMode(this)))
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                Prefs.setScriptMode(this@MainActivity, modes[position])
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }
}
