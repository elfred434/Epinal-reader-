package com.epinal.reader.kotlin.novels

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.epinal.core.Hashes
import com.epinal.core.NovelApi
import com.epinal.core.NovelServiceException
import com.epinal.reader.kotlin.App
import com.epinal.reader.kotlin.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import java.io.File

/**
 * Téléchargement des chapitres d'un roman en ligne :
 *  - jusqu'à 12 chapitres en parallèle, requêtes espacées, retries limités ;
 *  - reprise après interruption (les chapitres reçus restent en cache) ;
 *  - service au premier plan avec notification ;
 *  - avant création : re-vérification de la fraîcheur et de la stabilité de
 *    la liste ; en cas d'échec, aucun livre n'est créé.
 */
class NovelDownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val api by lazy { NovelApi() }
    private lateinit var store: OperationStore

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        store = OperationStore(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val slug = intent?.getStringExtra(EXTRA_SLUG)
        val title = intent?.getStringExtra(EXTRA_TITLE) ?: ""
        val author = intent?.getStringExtra(EXTRA_AUTHOR) ?: ""
        val description = intent?.getStringExtra(EXTRA_DESCRIPTION) ?: ""
        val bookId = intent?.getStringExtra(EXTRA_BOOK_ID)
        if (slug == null) { stopSelf(); return START_NOT_STICKY }

        androidx.core.app.ServiceCompat.startForeground(
            this, NOTIF_ID,
            notification(getString(R.string.telechargement_en_cours), title, 0, -1),
            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )

        scope.launch {
            val cache = File(cacheDir, "novels/$slug").apply { mkdirs() }
            var op = store.load()?.takeIf { it.slug == slug } ?: OperationStore.Operation(
                slug = slug, title = title, author = author, description = description,
                bookId = bookId, phase = "DOWNLOADING", received = 0, total = 0,
                manifest = "", error = null,
            )
            try {
                //1) Liste des chapitres (reprise possible : la liste peut avoir changé,
                //    on la reprend telle quelle, la stabilité sera revérifiée avant création).
                val chaptersResult = api.chapters(slug, requireFresh = false)
                val chapters = chaptersResult.chapters
                val manifest = Hashes.sha256Hex(
                    JSONArray(chapters.map { JSONArray().put(it.number).put(it.title) }).toString()
                        .toByteArray(Charsets.UTF_8),
                )
                op = op.copy(total = chapters.size, manifest = manifest, error = null, phase = "DOWNLOADING")
                store.save(op)

                val missing = chapters.filter { !File(cache, "${it.numberLabel()}.json").isFile }
                val semaphore = Semaphore(12)
                missing.chunked(24).forEach { batch ->
                    // Espacement simple entre les lots pour limiter la charge.
                    batch.map { chapter ->
                        scope.launch {
                            semaphore.withPermit {
                                var attempt = 0
                                while (true) {
                                    try {
                                        val content = api.content(slug, chapter.number)
                                        File(cache, "${chapter.numberLabel()}.json")
                                            .writeText(JSONArray(content.paragraphs).toString(), Charsets.UTF_8)
                                        break
                                    } catch (e: Exception) {
                                        attempt++
                                        if (attempt >= 3) { break }
                                        kotlinx.coroutines.delay(1000L * attempt * attempt)
                                    }
                                }
                            }
                        }
                    }.forEach { it.join() }
                    kotlinx.coroutines.delay(150) // espacement entre les lots
                    val received = chapters.count { File(cache, "${it.numberLabel()}.json").isFile }
                    op = op.copy(received = received)
                    store.save(op)
                    notifyProgress(op)
                }
                val stillMissing = chapters.count { !File(cache, "${it.numberLabel()}.json").isFile }
                if (stillMissing > 0) {
                    op = op.copy(error = "Chapitres manquants : $stillMissing. Réessayez pour reprendre.")
                    store.save(op)
                    notifyProgress(op)
                    stopForegroundCompat()
                    stopSelf()
                    return@launch
                }

                //2) Stabilité : re-vérification de la liste avant création de l'EPUB.
                val verify = api.chapters(slug, requireFresh = true)
                val manifestAfter = Hashes.sha256Hex(
                    JSONArray(verify.chapters.map { JSONArray().put(it.number).put(it.title) }).toString()
                        .toByteArray(Charsets.UTF_8),
                )
                if (manifestAfter != manifest) {
                    op = op.copy(error = "La liste a changé pendant le téléchargement : création annulée.")
                    store.save(op)
                    notifyProgress(op)
                    stopForegroundCompat(); stopSelf(); return@launch
                }

                //3) Construction de l'EPUB (identifiants stables) → phase READY.
                val contents = verify.chapters.associate { chapter ->
                    val arr = JSONArray(File(cache, "${chapter.numberLabel()}.json").readText(Charsets.UTF_8))
                    chapter.number to (0 until arr.length()).map { arr.getString(it) }
                }
                val novel = com.epinal.core.OnlineNovel(
                    slug = slug,
                    title = op.title.ifBlank { slug },
                    author = op.author,
                    description = op.description,
                    chapterCount = verify.chapters.size,
                    coverUrl = "",
                )
                val epub = NovelApi.buildOnlineEpub(novel, verify.chapters, contents)
                File(cache, "ready.epub").writeBytes(epub)
                op = op.copy(phase = "READY", received = verify.chapters.size, error = null)
                store.save(op)
                notifyProgress(op)
            } catch (e: NovelServiceException) {
                op = op.copy(error = e.message ?: getString(R.string.erreur_service))
                store.save(op)
                notifyProgress(op)
            } catch (e: Exception) {
                op = op.copy(error = e.message ?: getString(R.string.erreur))
                store.save(op)
                notifyProgress(op)
            } finally {
                stopForegroundCompat()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun notifyProgress(op: OperationStore.Operation) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        manager.notify(
            NOTIF_ID,
            notification(
                if (op.isReady) getString(R.string.telechargement_termine)
                else getString(R.string.telechargement_en_cours),
                op.title,
                op.received,
                op.total,
            ),
        )
    }

    private fun notification(text: String, title: String, received: Int, total: Int): Notification {
        val intent = PendingIntent.getActivity(
            this, 0,
            Intent(this, OperationsActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(this, App.CHANNEL_DOWNLOADS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title.ifBlank { getString(R.string.romans_en_ligne) })
            .setContentText(if (total > 0) "$text ($received/$total)" else text)
            .setContentIntent(intent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        return builder.build()
    }

    private fun stopForegroundCompat() {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            stopForeground(android.app.Service.STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_SLUG = "slug"
        const val EXTRA_TITLE = "title"
        const val EXTRA_AUTHOR = "author"
        const val EXTRA_DESCRIPTION = "description"
        const val EXTRA_BOOK_ID = "bookId"
        private const val NOTIF_ID = 42

        fun start(context: Context, slug: String, bookId: String? = null, title: String = "", author: String = "", description: String = "") {
            val intent = Intent(context, NovelDownloadService::class.java)
                .putExtra(EXTRA_SLUG, slug)
                .putExtra(EXTRA_BOOK_ID, bookId)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_AUTHOR, author)
                .putExtra(EXTRA_DESCRIPTION, description)
            context.startForegroundService(intent)
        }
    }
}
