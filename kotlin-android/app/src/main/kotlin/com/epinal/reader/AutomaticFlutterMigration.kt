package com.epinal.reader

import android.content.Context
import com.epinal.core.LegacyBookImporter
import com.epinal.core.LegacySnapshot
import com.epinal.core.ReadingPositionCode
import com.epinal.core.TypedPreferences
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/** Resumable, copy-only first launch transition. Never modifies Flutter files or preferences. */
object AutomaticFlutterMigration {
    private val lock=Any()
    data class Outcome(val imported:Int,val pending:Int,val problems:Int)
    fun needsMigration(context:Context):Boolean {
        val source=File(context.applicationInfo.dataDir,"app_flutter")
        val prefs=context.getSharedPreferences("FlutterSharedPreferences",Context.MODE_PRIVATE)
        return source.isDirectory && (prefs.contains("flutter.library.v2") || File(source,"novel-operations/status.json").isFile)
    }
    fun run(context:Context):Outcome? = synchronized(lock) {
        if(!needsMigration(context)) return@synchronized null
        val prefs=context.getSharedPreferences("FlutterSharedPreferences",Context.MODE_PRIVATE)
        val source=File(context.applicationInfo.dataDir,"app_flutter")
        val parent=File(context.filesDir,"legacy-snapshots")
        val snapshot=File(parent,"flutter-snapshot-v1")
        val target=File(context.filesDir,"legacy-import")
        if(!snapshot.exists()) LegacySnapshot.create(source,TypedPreferences.encode(prefs.all),parent)
        else LegacySnapshot.verify(snapshot)
        val fingerprint=ReadingPositionCode.hashFile(File(snapshot,"manifest.json"))
        // v1 was written even for failed imports; re-evaluate those journals once.
        val marker=File(target,"automatic-copy-v2.done")
        if(marker.exists()) {
            if(!marker.isFile || marker.length()>100 || marker.readText(Charsets.UTF_8)!=fingerprint) throw IllegalStateException("Journal de migration automatique incohérent ; données préservées.")
            return@synchronized null
        }
        val result=LegacyBookImporter.importCopies(snapshot,target)
        // Pending online books are intentionally not errors. Failed copies remain retryable.
        if(result.problems>0) return@synchronized Outcome(result.imported,result.pending,result.problems)
        val temp=File(target,".automatic-${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(temp).use {it.write(fingerprint.toByteArray(Charsets.UTF_8));it.flush();it.fd.sync()}
            if(marker.exists() || !temp.renameTo(marker)) throw IllegalStateException("Journal de migration automatique inaccessible.")
        } finally {temp.delete()}
        Outcome(result.imported,result.pending,result.problems)
    }
}
