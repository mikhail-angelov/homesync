package com.bconf.homesync

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.View
import android.view.WindowInsets
import android.widget.Toast
import androidx.activity.ComponentActivity

abstract class SyncActivity : ComponentActivity() {
    private var waitingForStorage = false
    private var notificationAsked = false

    protected fun installContent(view: View) {
        if (Build.VERSION.SDK_INT >= 30) view.setOnApplyWindowInsetsListener { target, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or
                WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            target.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(view)
    }

    protected fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    override fun onResume() {
        super.onResume()
        if (waitingForStorage) {
            waitingForStorage = false
            if (hasFolderAccess()) enable()
        }
        SyncService.visible = true
    }

    override fun onPause() {
        SyncService.visible = false
        super.onPause()
    }

    protected fun enable() {
        when {
            Build.VERSION.SDK_INT == 29 && !hasFolderAccess() ->
                requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE), 3)
            !hasFolderAccess() -> {
                waitingForStorage = true
                startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:$packageName")))
            }
            Build.VERSION.SDK_INT >= 37 &&
                checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK") != PackageManager.PERMISSION_GRANTED ->
                requestPermissions(arrayOf("android.permission.ACCESS_LOCAL_NETWORK"), 1)
            Build.VERSION.SDK_INT >= 33 && !notificationAsked &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED -> {
                notificationAsked = true
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
            }
            else -> startForegroundService(Intent(this, SyncService::class.java))
        }
    }

    override fun onRequestPermissionsResult(code: Int, names: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(code, names, results)
        if (code == 3 && !hasFolderAccess()) toast("Для записи в Загрузки / Sync нужен доступ к памяти")
        else if (code == 2 || results.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            enable()
        } else toast("Разрешите доступ к локальной сети")
    }

}
