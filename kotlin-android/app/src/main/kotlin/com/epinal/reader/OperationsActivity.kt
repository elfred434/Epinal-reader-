package com.epinal.reader

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.epinal.core.NativeLibrary
import com.epinal.core.LegacyPendingMaterialization
import com.epinal.core.NovelJobStore
import java.io.File
import java.util.concurrent.Executors

/** Experimental single-operation view. It does not mutate Flutter data. */
class OperationsActivity :ThemedActivity() {
    private val io = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val store by lazy { NovelJobStore(File(filesDir, "native-operations")) }
    private lateinit var body: LinearLayout
    private var running = false
    private var busy = false
    private fun dp(n:Int)=(resources.displayMetrics.density*n).toInt()
    private fun button(label:String, action:()->Unit)=Button(this).apply { text=label; isAllCaps=false; setOnClickListener { action() } }
    private fun message(text:String) { if (!isFinishing && !isDestroyed) Toast.makeText(this,text,Toast.LENGTH_LONG).show() }
    private val poll = object : Runnable {
        override fun run() { if (running) { render(); handler.postDelayed(this, 2000) } }
    }
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        body=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(20),dp(20),dp(20),dp(20)) }
        setContentView(body)
    }
    override fun onResume() { super.onResume(); running=true; handler.post(poll) }
    override fun onPause() { running=false; handler.removeCallbacks(poll); super.onPause() }
    override fun onDestroy() { io.shutdown(); super.onDestroy() }
    private fun render() {
        body.removeAllViews()
        body.addView(button("← Bibliothèque") { finish() })
        body.addView(TextView(this).apply { text="Opérations · prototype"; textSize=24f })
        if (busy) { body.addView(TextView(this).apply { text="Finalisation en cours…" }); return }
        val job=try { store.read() } catch (e:Exception) {
            body.addView(TextView(this).apply { text="État illisible ; les fichiers sont conservés." }); return
        }
        if (job==null) { body.addView(TextView(this).apply { text="Aucune opération." }); return }
        val state=job.optString("state")
        body.addView(TextView(this).apply { text=job.optString("title"); textSize=19f; setPadding(0,dp(15),0,dp(5)) })
        body.addView(TextView(this).apply { text="État : $state\n${job.optString("message")}\n${job.optInt("done")} / ${job.optInt("total")} chapitres" })
        if (state in setOf("ready","imported")) {
            val identity=job.optString("updateIdentity")
            if(identity.isNotBlank()) {
                body.addView(button("Examiner la mise à jour") {
                    val intent=Intent(this,EditionUpdateActivity::class.java).putExtra("reviewOperation",true)
                    if(identity.startsWith("legacy:")) intent.putExtra("legacyId",identity.removePrefix("legacy:"))
                    else if(identity.startsWith("native:")) intent.putExtra("bookId",identity.removePrefix("native:"))
                    else {message("Identité invalide ; résultat conservé.");return@button}
                    startActivity(intent)
                })
                body.addView(button("Retirer le résultat téléchargé") {
                    AlertDialog.Builder(this).setTitle("Retirer cette mise à jour ?")
                        .setMessage("Le résultat téléchargé sera retiré. Le livre et les chapitres en cache restent conservés.")
                        .setNegativeButton("Annuler",null).setPositiveButton("Retirer") {_,_->
                            try {store.discardReadyUpdate(identity,job.getString("operationId"));render()} catch(e:Exception) {message("Retrait impossible : ${e.message}")}
                        }.show()
                })
            } else {
                body.addView(button("Ajouter à la bibliothèque") { finalise() }.apply { isEnabled=!busy })
                if(state=="ready") body.addView(button("Retirer l’opération") {
                    AlertDialog.Builder(this).setTitle("Retirer cette opération ?")
                        .setMessage("Le résultat téléchargé sera retiré. Le cache des chapitres reste conservé pour un nouveau téléchargement.")
                        .setNegativeButton("Annuler",null).setPositiveButton("Retirer") {_,_->
                            try {store.discardReadyNewBook();render()} catch(e:Exception) {message("Retrait impossible : ${e.message}")}
                        }.show()
                })
            }
        } else if (state in setOf("queued","running","failed","cancelled")) {
            if (NovelDownloadService.active.get()) {
                body.addView(TextView(this).apply { text="Le service est actif. Android peut interrompre une opération ; la reprise reste manuelle." })
                if(state in setOf("queued","running")) body.addView(button("Arrêter le téléchargement") {confirmCancel()})
            }
            else {
                body.addView(button("Reprendre le téléchargement") { resumeJob() }.apply { isEnabled=!busy })
                if(state in setOf("queued","running")) body.addView(button("Arrêter le téléchargement") {confirmCancel()})
            }
            if (state in setOf("failed","cancelled") && !NovelDownloadService.active.get()) {
                body.addView(button("Retirer l’opération arrêtée") {
                    AlertDialog.Builder(this).setMessage("Retirer uniquement le suivi ? Les chapitres déjà téléchargés resteront dans le cache.")
                        .setNegativeButton("Annuler",null).setPositiveButton("Retirer") { _, _ ->
                            try { if (NovelDownloadService.active.get()) throw IllegalStateException("Le service est encore actif."); store.discardFailed(); render() } catch(e:Exception) { message(e.message ?: "Impossible de retirer l’opération.") }
                        }.show()
                })
            }
        }
    }
    private fun confirmCancel() {
        AlertDialog.Builder(this).setTitle("Arrêter le téléchargement ?")
            .setMessage("Les chapitres déjà téléchargés seront conservés pour une reprise.")
            .setNegativeButton("Continuer",null).setPositiveButton("Arrêter") {_,_->
                try {store.cancel();NovelDownloadService.requestCancellation();message("Téléchargement arrêté ; cache conservé.")}
                catch(e:Exception) {message("Arrêt impossible : ${e.message}")}
                render()
            }.show()
    }
    private fun resumeJob() {
        if (busy || NovelDownloadService.active.get()) return
        try {
            store.retry()
            val intent=Intent(this,NovelDownloadService::class.java)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
            message("Reprise demandée.")
        } catch(e:Exception) { message("Reprise impossible : ${e.message}") }
        render()
    }
    private fun finalise() {
        if (busy) return
        busy=true; render()
        io.execute {
            try {
                val job=store.read() ?: throw IllegalStateException("Opération introuvable.")
                val book=if(job.optString("legacyBookId").isNotBlank())
                    LegacyPendingMaterialization.finish(File(filesDir,"legacy-snapshots/flutter-snapshot-v1"),File(filesDir,"legacy-import"),store)
                else store.importReady(NativeLibrary(File(filesDir,"native-library")))
                runOnUiThread { busy=false; if (!isFinishing && !isDestroyed) { message("Ajouté : ${book.title}"); render() } }
            } catch(e:Exception) { runOnUiThread { busy=false; if (!isFinishing && !isDestroyed) { message("Finalisation impossible : ${e.message}"); render() } } }
        }
    }
}
