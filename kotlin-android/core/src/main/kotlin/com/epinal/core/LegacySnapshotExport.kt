package com.epinal.core

import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.FilterOutputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Portable, verified snapshot export. Does not delete or modify the snapshot or source data. */
object LegacySnapshotExport {
    private fun digest(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt() and 255)}
    /** The caller owns the output stream. On error it may contain a partial ZIP and must not be treated as a backup. */
    fun write(snapshot:File,output:OutputStream) {
        LegacySnapshot.verify(snapshot)
        val root=snapshot.canonicalFile
        val manifestFile=File(root,"manifest.json")
        val manifest=manifestFile.readBytes()
        val metadata=JSONObject(manifest.toString(Charsets.UTF_8))
        val entries=metadata.getJSONArray("files")
        val files=(0 until entries.length()).map {entries.getJSONObject(it)}
        // A second verification and manifest comparison fail closed on concurrent modifications.
        LegacySnapshot.verify(root)
        if(!manifest.contentEquals(manifestFile.readBytes())) throw IOException("La copie a changé pendant l’export.")
        ZipOutputStream(object:FilterOutputStream(output) { override fun close() {flush()} }).use { zip ->
        fun begin(name:String) { zip.putNextEntry(ZipEntry(name).apply {time=0}) }
        fun bytes(name:String,data:ByteArray) {begin(name);zip.write(data);zip.closeEntry()}
        fun file(name:String,source:File,expected:String,expectedSize:Long) {
            val hash=MessageDigest.getInstance("SHA-256");var size=0L
            begin(name)
            source.inputStream().use { input ->
                val buffer=ByteArray(8192)
                while(true) {val n=input.read(buffer);if(n<0)break;size+=n;hash.update(buffer,0,n);zip.write(buffer,0,n)}
            }
            zip.closeEntry()
            val actual=hash.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
            if(size!=expectedSize || actual!=expected) throw IOException("La copie a changé pendant l’export : $name")
        }
        bytes("manifest.json",manifest)
        val prefs=File(root,"preferences.json")
        file("preferences.json",prefs,metadata.getString("preferencesSha256"),prefs.length())
        for(entry in files) {
            val path=entry.getString("path")
            file("app_flutter/$path",File(root,"app_flutter/$path"),entry.getString("sha256"),entry.getLong("size"))
        }
        if(digest(manifestFile.readBytes())!=digest(manifest)) throw IOException("Manifeste modifié pendant l’export.")
        zip.finish();zip.flush()
        }
    }
}
