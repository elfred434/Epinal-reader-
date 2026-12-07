package com.epinal.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.math.BigDecimal
import java.security.MessageDigest
import java.util.UUID

/** Convert verified Flutter chapter caches into a NEW Kotlin cache. No operation is started here. */
object LegacyDownloadCacheRecovery {
    private val lock=Any()
    private fun within(child:File,parent:File)=child.path==parent.path || child.path.startsWith(parent.path+File.separator)
    // Match Dart jsonEncode for titles; mismatch of any encoding/number is rejected, never guessed.
    private fun quote(s:String):String {
        val result=StringBuilder("\"")
        for (c in s) when(c) {
            '"' -> result.append("\\\""); '\\' -> result.append("\\\\"); '\b' -> result.append("\\b")
            '\u000c' -> result.append("\\f"); '\n' -> result.append("\\n"); '\r' -> result.append("\\r"); '\t' -> result.append("\\t")
            else -> if(c.code<32) result.append("\\u%04x".format(c.code)) else result.append(c)
        }
        return result.append('"').toString()
    }
    fun flutterManifest(chapters:List<Chapter>):String {
        if (chapters.isEmpty() || chapters.size>4900) throw IOException("Liste de chapitres invalide.")
        val numbers=chapters.map { chapter ->
            val n=BigDecimal(chapter.number).stripTrailingZeros()
            if(n.toPlainString()!=chapter.number) throw IOException("Numéro non canonique.")
            n
        }
        if(numbers.toSet().size!=numbers.size || numbers.zipWithNext().any {it.first>=it.second}) throw IOException("Liste de chapitres non ordonnée.")
        val json=chapters.joinToString(",",prefix="[",postfix="]") { "[${it.number},${quote(it.title)}]" }
        return MessageDigest.getInstance("SHA-256").digest(json.toByteArray(Charsets.UTF_8)).joinToString("") {"%02x".format(it.toInt() and 255)}
    }
    /** The caller must supply the current, freshly fetched chapter list and ensure no concurrent writer. */
    fun recover(snapshot:File, slug:String, chapters:List<Chapter>, refresh:Boolean, destinationRoot:File):Int = synchronized(lock) {
        NovelApi.validSlug(slug)
        val source=snapshot.canonicalFile;val root=destinationRoot.canonicalFile
        if(within(source,root) || within(root,source)) throw IOException("Dossiers de cache incompatibles.")
        LegacySnapshot.verify(source)
        val manifest=JSONObject(File(source,"manifest.json").readText(Charsets.UTF_8)).getJSONArray("files")
        val hashes=(0 until manifest.length()).associate { i -> manifest.getJSONObject(i).let { it.getString("path") to it.getString("sha256") } }
        val saved=hashes.keys
        fun hash(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {"%02x".format(it.toInt() and 255)}
        val prefix="novel-downloads/$slug/"
        if(prefix+"manifest.json" !in saved) throw IOException("Manifeste Flutter absent.")
        val legacyDir=File(source,"app_flutter/$prefix")
        val metadata=File(legacyDir,"manifest.json").readBytes()
        if(hash(metadata)!=hashes[prefix+"manifest.json"]) throw IOException("Manifeste Flutter altéré.")
        val old=JSONObject(metadata.toString(Charsets.UTF_8))
        if(old.optString("hash")!=flutterManifest(chapters) || !old.has("refresh") || old.getBoolean("refresh")!=refresh)
            throw IOException("La liste ou le mode des chapitres a changé ; cache Flutter conservé.")
        if(!root.exists() && !root.mkdirs()) throw IOException("Dossier de cache inaccessible.")
        val dest=File(root,slug)
        fun paragraphs(chapter:Chapter):List<String>? {
            val relative=prefix+chapter.number+".json"
            if(relative !in saved) return null
            val file=File(legacyDir,chapter.number+".json")
            if(!file.isFile || file.length()>8L*1024*1024) throw IOException("Chapitre Flutter illisible ou trop volumineux.")
            val bytes=file.readBytes()
            if(hash(bytes)!=hashes[relative]) throw IOException("Chapitre Flutter altéré.")
            val array=JSONArray(bytes.toString(Charsets.UTF_8))
            return (0 until array.length()).map { i -> array.get(i) as? String ?: throw IOException("Chapitre Flutter invalide.") }
        }
        if(dest.exists()) {
            if(!dest.isDirectory || !File(dest,"manifest.json").isFile) throw IOException("Cache Kotlin déjà présent mais non vérifiable.")
            val existing=DownloadCache(root);existing.prepare(slug,chapters,refresh)
            var checked=0
            for(chapter in chapters) {
                val oldText=paragraphs(chapter) ?: continue
                if(existing.read(slug,chapter)!=oldText) throw IOException("Cache Kotlin différent ; aucun fichier remplacé.")
                checked++
            }
            return@synchronized checked
        }
        val stage=File(root,".recovery-${UUID.randomUUID()}.tmp")
        if(!stage.mkdir()) throw IOException("Dossier de préparation inaccessible.")
        try {
            val cache=DownloadCache(stage);cache.prepare(slug,chapters,refresh)
            var count=0
            for(chapter in chapters) {
                val texts=paragraphs(chapter) ?: continue
                cache.save(slug,chapter,texts);count++
            }
            if(dest.exists() || !File(stage,slug).renameTo(dest)) throw IOException("Activation du cache impossible.")
            count
        } finally {stage.deleteRecursively()}
    }
}
