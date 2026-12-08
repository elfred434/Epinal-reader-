package com.epinal.reader

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.epinal.core.DownloadCache
import com.epinal.core.EpubBuilder
import com.epinal.core.Novel
import com.epinal.core.NovelApi
import com.epinal.core.NovelDownloader
import com.epinal.core.NovelJobStore
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** Internal prototype service. Results remain private until explicit finalisation. */
class NovelDownloadService : Service() {
    private val stopRequested = AtomicBoolean(false)
    @Volatile private var currentRun: String? = null
    private var thread: Thread? = null
    private var lastStartId = 0
    private var cpu: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private val store by lazy { NovelJobStore(File(filesDir, "native-operations")) }
    companion object {
        private const val CHANNEL = "epinal-kotlin-downloads"
        private const val ID = 8301
        val active = AtomicBoolean(false)
        private val lifecycleGuard = Any()
        private var instance:NovelDownloadService?=null
        fun requestCancellation() = synchronized(lifecycleGuard) {
            instance?.let {it.stopRequested.set(true);it.thread?.interrupt()}
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        makeChannel()
        startForeground(ID, notification("Préparation du téléchargement"))
        synchronized(lifecycleGuard) {
            lastStartId = startId
            instance=this
            if (active.compareAndSet(false, true)) {
                stopRequested.set(false)
                thread = Thread({ runTransfer() }, "epinal-kotlin-download").also { it.start() }
            }
        }
        return START_STICKY
    }
    private fun runTransfer() {
        var run: String? = null
        try {
            val started = store.startRun() ?: return
            run = started.first; currentRun = run
            val job = started.second
            val novel = Novel(job.getString("slug"), job.getString("title"), job.optString("author", ""),
                job.optString("description", ""), job.optInt("chapterCount", 0), job.optString("coverImageUrl", ""))
            acquireLocks()
            val token = run
            val updateIdentity=job.optString("updateIdentity")
            val cacheRoot=if(updateIdentity.isNotBlank()) {
                val operation=job.getString("operationId")
                if(java.util.UUID.fromString(operation).toString()!=operation) throw IllegalStateException("Opération invalide.")
                File(filesDir,"native-refresh-downloads/$operation")
            } else File(filesDir,"native-downloads")
            val downloader = NovelDownloader(NovelApi(), DownloadCache(cacheRoot),
                onWaiting = { message ->
                    if (!stopRequested.get() && store.patchRun(token, mapOf("message" to message))) updateNotification(message)
                },
                onProgress = { done, total ->
                    if (!stopRequested.get() && store.patchRun(token, mapOf("done" to done, "total" to total))) updateNotification("$done / $total chapitres · ${novel.title}")
                })
            val result = downloader.collect(novel.slug, job.optBoolean("refresh", false)) { stopRequested.get() }
            if (stopRequested.get()) return
            val epub = EpubBuilder.build(novel, result)
            if (stopRequested.get()) return
            if (store.saveRun(token, epub)) updateNotification("Roman prêt : la finalisation reste nécessaire.")
        } catch (e: Exception) {
            if (!stopRequested.get() && run != null) {
                try { store.patchRun(run, mapOf("state" to "failed", "message" to (e.message ?: "Téléchargement interrompu."))) } catch (_: Exception) {}
            }
        } finally {
            releaseLocks()
            currentRun = null
            synchronized(lifecycleGuard) {
                active.set(false)
                stopSelf(lastStartId)
            }
        }
    }
    private fun acquireLocks() {
        try {
            cpu = (getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:novel-download").apply { acquire(6 * 60 * 60 * 1000L) }
            @Suppress("DEPRECATION")
            wifi = (applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)
                ?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "$packageName:novel-wifi")?.apply { acquire() }
        } catch (_: Exception) { /* A missing optional lock must not lose the cache. */ }
    }
    private fun releaseLocks() {
        try { cpu?.takeIf { it.isHeld }?.release() } catch (_: Exception) {}
        try { wifi?.takeIf { it.isHeld }?.release() } catch (_: Exception) {}
        cpu = null; wifi = null
    }
    private fun makeChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(NotificationChannel(CHANNEL, "Téléchargements de romans", NotificationManager.IMPORTANCE_LOW))
        }
    }
    private fun notification(text: String): Notification {
        val intent = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, CHANNEL) else @Suppress("DEPRECATION") Notification.Builder(this)
        return builder.setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle("Épinal Kotlin · téléchargement")
            .setContentText(text).setContentIntent(intent).setOngoing(true).setOnlyAlertOnce(true).build()
    }
    private fun updateNotification(text: String) {
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(ID, notification(text))
    }
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopRequested.set(true)
        try { currentRun?.let { store.patchRun(it, mapOf("state" to "failed", "message" to "Android a interrompu le service ; ouvrez l’application pour reprendre.")) } } catch (_: Exception) {}
        stopSelf(startId)
    }
    override fun onDestroy() {
        stopRequested.set(true)
        thread?.interrupt()
        synchronized(lifecycleGuard) {if(instance===this) instance=null}
        releaseLocks()
        super.onDestroy()
    }
}
