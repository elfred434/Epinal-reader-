package com.epinal.reader

import android.content.Context
import android.content.Intent
import android.os.Build
import com.epinal.core.LegacyPendingDownload
import com.epinal.core.NovelJobStore
import java.io.File

/** UI entry point for downloading the chapters of a pending Flutter book.
 * Preparation is read-only over the snapshot; the service stays resumable from Opérations. */
object PendingChapterDownload {
    data class Launch(val created: Boolean, val state: String)
    /** Must run off the UI thread. Never modifies Flutter data. */
    fun prepare(context: Context, legacyId: String): LegacyPendingDownload.Prepared {
        val files = context.filesDir
        return LegacyPendingDownload.prepare(
            File(files, "legacy-snapshots/flutter-snapshot-v1"),
            File(files, "legacy-import"),
            NovelJobStore(File(files, "native-operations")),
            legacyId,
        )
    }
    /** Must run off the UI thread. Starts or resumes the service only for an unfinished job. */
    fun prepareAndLaunch(context: Context, legacyId: String): Launch {
        val prepared = prepare(context, legacyId)
        val state = NovelJobStore(File(context.filesDir, "native-operations")).read()?.optString("state")
            ?: throw IllegalStateException("État d’opération introuvable.")
        if (state in setOf("queued", "failed", "cancelled", "running")) startService(context)
        return Launch(prepared.created, state)
    }
    fun startService(context: Context) {
        val intent = Intent(context, NovelDownloadService::class.java)
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
    }
}
