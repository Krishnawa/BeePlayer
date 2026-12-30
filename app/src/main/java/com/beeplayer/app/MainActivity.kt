package com.beeplayer.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import com.beeplayer.app.ui.Root

class MainActivity : ComponentActivity() {
    private val permission =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
        else Manifest.permission.READ_EXTERNAL_STORAGE

    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { load() }

    private fun load() {
        if (checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) Player.scan()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        Player.init(this)
        if (savedInstanceState == null) Player.opened(intent)
        val wanted = mutableListOf(permission)
        if (Build.VERSION.SDK_INT >= 33) wanted += Manifest.permission.POST_NOTIFICATIONS
        ask.launch(wanted.toTypedArray())
        setContent { Root() }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); Player.opened(intent) }
    override fun onResume() {
        super.onResume(); load()
        if (Prefs.floatingBar && !Settings.canDrawOverlays(this)) Prefs.floatingBar = false
    }
    override fun onStart() { super.onStart(); FloatingBar.appOpen = true }
    override fun onStop() { super.onStop(); FloatingBar.appOpen = false }
}
