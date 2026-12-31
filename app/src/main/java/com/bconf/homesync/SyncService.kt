package com.bconf.homesync

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Binder
import android.os.Handler
import android.os.Looper
import java.io.IOException
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

class SyncService : Service() {
    companion object {
        const val RESCAN = "com.bconf.homesync.RESCAN"
        @Volatile var state = SyncState()
            private set
        @Volatile var visible = false
        // A new service must wait for the previous native process to release its database.
        private val worker = ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy = true }
    }

    private lateinit var timer: ScheduledFuture<*>
    private var ticks = 0
    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private val multicast by lazy {
        applicationContext.getSystemService(WifiManager::class.java).createMulticastLock("HomeSync")
    }
    private var engine: SyncEngine? = null
    private var engineNetwork: Network? = null
    private var failures = 0
    @Volatile private var closed = false
    private val networks = object : ConnectivityManager.NetworkCallback() {
        override fun onLost(network: Network) = refresh()
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = refresh()
    }

    inner class SettingsBinder : Binder() {
        fun edit(change: SyncEngine.() -> Unit, done: (Throwable?) -> Unit) {
            worker.execute {
                val result = runCatching {
                    val active = checkNotNull(engine) { "Дождитесь подключения к сети" }
                    active.change()
                    publish(SyncState("Подключаемся", running = true))
                }
                Handler(Looper.getMainLooper()).post { done(result.exceptionOrNull()) }
            }
        }
    }

    override fun onBind(intent: Intent) = SettingsBinder()

    override fun onCreate() {
        super.onCreate()
        notifications.createNotificationChannel(NotificationChannel(
            "sync", "Связь с компьютерами", NotificationManager.IMPORTANCE_LOW
        ))
        state = SyncState("Запуск", running = true)
        startForeground(1, notification(state.title))
        connectivity.registerDefaultNetworkCallback(networks)
        timer = worker.scheduleWithFixedDelay({
            if (visible || failures > 0 || ticks++ % 5 == 0) update(false)
        }, 0, 3, TimeUnit.SECONDS)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == RESCAN) worker.execute { update(true) }
        return START_STICKY
    }

    @Synchronized private fun refresh() {
        if (!closed) worker.execute { update(false) }
    }

    private fun notification(title: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "sync")
            .setSmallIcon(R.drawable.ic_home).setContentTitle("HomeSync")
            .setContentText(title).setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).build()
    }

    @Synchronized private fun publish(next: SyncState) {
        if (closed) return
        if (next.title != state.title) notifications.notify(1, notification(next.title))
        state = next
    }

    private fun update(rescan: Boolean) {
        if (closed) return
        try {
            val network = connectivity.activeNetwork
            val caps = connectivity.getNetworkCapabilities(network)
            val wifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            val allowMobile = mobileSync
            val cellular = !wifi && allowMobile && caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
            if (!wifi && !cellular) {
                disconnect()
                publish(SyncState(if (allowMobile) "Ждём сеть" else "Ждём Wi-Fi", running = true))
                return
            }
            check(hasFolderAccess()) { "Разрешите доступ к папке загрузок" }
            if (engineNetwork != network) disconnect()
            val current = engine ?: SyncEngine(this, cellular).also {
                it.start()
                engine = it
                engineNetwork = network
                if (wifi) multicast.acquire()
            }
            publish(current.status(rescan))
            failures = 0
        } catch (e: Exception) {
            if (e is IOException && engine != null && ++failures < 6) {
                publish(SyncState("Подключаемся", running = true))
            } else {
                disconnect()
                publish(SyncState("Не удалось запустить", detail = e.message.orEmpty()))
                stopSelf()
            }
        }
    }

    private fun disconnect() {
        engine?.stop()
        engine = null
        engineNetwork = null
        failures = 0
        if (multicast.isHeld) multicast.release()
    }

    @Synchronized override fun onDestroy() {
        closed = true
        timer.cancel(false)
        connectivity.unregisterNetworkCallback(networks)
        worker.execute { disconnect() }
        if (state.running) state = SyncState()
        super.onDestroy()
    }
}
