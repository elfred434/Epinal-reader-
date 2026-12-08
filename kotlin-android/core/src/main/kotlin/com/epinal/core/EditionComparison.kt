package com.epinal.core

import org.w3c.dom.Element
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Read-only comparison results refer to exact source bytes, not names or dates. */
data class EditionConflict(val path:String,val title:String,val chapter:Boolean,val oldExcerpt:String,val newExcerpt:String)
data class EditionComparison(val oldHash:String,val incomingHash:String,val incomingTitle:String,val added:List<String>,val conflicts:List<EditionConflict>)

/** Conservative EPUB update: refuses incompatible structure and never modifies either source. */
object EditionUpdates {
    private const val MAX_ARCHIVE=50L*1024*1024
    private data class Item(val id:String,val path:String,val media:String,val properties:Set<String>)
    private data class Edition(val packagePath:String,val title:String,val items:Map<String,Item>,val spine:List<Item>,val ncx:String?,val fileNames:List<String>)
    private fun hash(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt() and 255)}
    private fun direct(parent:Element,name:String):List<Element> {
        val list=parent.childNodes
        return (0 until list.length).mapNotNull {list.item(it) as? Element}.filter {(it.localName ?: it.tagName)==name}
    }
    private fun readEdition(file:File,zip:ZipFile):Edition {
        if(!file.isFile || file.length() !in 1..MAX_ARCHIVE) throw IOException("Chaque EPUB doit faire moins de 50 Mo.")
        val archive=EpubArchive(file);archive.inspect(zip)
        if(archive.read(zip,"mimetype").toString(Charsets.UTF_8).trim()!="application/epub+zip") throw IOException("EPUB invalide.")
        val container=EpubArchive.xml(archive.read(zip,"META-INF/container.xml")).documentElement
        val roots=EpubArchive.nodes(container,"rootfile")
        if(roots.size!=1) throw IOException("EPUB à plusieurs rendus non pris en charge.")
        val packagePath=EpubArchive.safePath(roots.single().getAttribute("full-path"))
        val document=EpubArchive.xml(archive.read(zip,packagePath)).documentElement
        val manifest=EpubArchive.nodes(document,"manifest").singleOrNull() ?: throw IOException("Manifeste EPUB invalide.")
        val spine=EpubArchive.nodes(document,"spine").singleOrNull() ?: throw IOException("Ordre de lecture EPUB invalide.")
        val items=linkedMapOf<String,Item>();val paths=mutableSetOf<String>()
        for(element in direct(manifest,"item")) {
            val id=element.getAttribute("id");if(id.isBlank() || items.containsKey(id)) throw IOException("Ressources EPUB ambiguës.")
            val path=EpubArchive.href(packagePath,element.getAttribute("href"))
            if(!paths.add(path) || zip.getEntry(path)?.isDirectory!=false) throw IOException("Ressource EPUB ambiguë ou manquante.")
            val properties=element.getAttribute("properties").split(Regex("\\s+")).filter {it.isNotBlank()}.toSet()
            items[id]=Item(id,path,element.getAttribute("media-type"),properties)
        }
        val used=mutableSetOf<String>()
        val sections=direct(spine,"itemref").map {element ->
            val id=element.getAttribute("idref")
            if(element.getAttribute("linear")=="no" || !used.add(id)) throw IOException("Ordre de lecture EPUB non pris en charge.")
            items[id] ?: throw IOException("Section EPUB absente.")
        }
        if(sections.isEmpty()) throw IOException("Aucune section de lecture.")
        val title=EpubArchive.nodes(document,"metadata").firstOrNull()?.let {EpubArchive.nodes(it,"title").firstOrNull()?.textContent?.trim()}.orEmpty()
        val names=zip.entries().asSequence().filter {!it.isDirectory}.map {it.name}.toList()
        return Edition(packagePath,title,items,sections,spine.getAttribute("toc").ifBlank {null},names)
    }
    private fun text(bytes:ByteArray):String? = try {
        val doc=EpubArchive.xml(bytes).documentElement
        val body=EpubArchive.nodes(doc,"body").firstOrNull() ?: doc
        body.textContent.replace(Regex("\\s+")," ").trim()
    } catch(_:Exception) {null}
    private fun title(path:String,bytes:ByteArray):String = try {
        val doc=EpubArchive.xml(bytes).documentElement
        val heading=listOf("h1","h2","title").asSequence().mapNotNull {EpubArchive.nodes(doc,it).firstOrNull()}.firstOrNull()
        heading?.textContent?.replace(Regex("\\s+")," ")?.trim()?.takeIf {it.isNotEmpty()}?.let {if(it.length>100) it.take(100)+"…" else it}
            ?: path.substringAfterLast('/')
    } catch(_:Exception) {path.substringAfterLast('/')}
    private fun excerpts(before:ByteArray,after:ByteArray):Pair<String,String> {
        val a=text(before);val b=text(after)
        if(a==null || b==null) return "(Aperçu du texte indisponible.)" to "(Aperçu du texte indisponible.)"
        var diff=0
        while(diff<minOf(a.length,b.length) && a[diff]==b[diff]) diff++
        if(a==b) diff=0
        fun excerpt(value:String):String {
            val start=(diff-180).coerceIn(0,value.length);val end=(start+900).coerceAtMost(value.length)
            return (if(start>0) "…" else "")+value.substring(start,end)+(if(end<value.length) "…" else "")
        }
        return excerpt(a) to excerpt(b)
    }
    fun compare(old:File,incoming:File):EditionComparison {
        if(!old.isFile || !incoming.isFile || old.length() !in 1..MAX_ARCHIVE || incoming.length() !in 1..MAX_ARCHIVE) throw IOException("Chaque EPUB doit faire moins de 50 Mo.")
        val oldHash=ReadingPositionCode.hashFile(old);val newHash=ReadingPositionCode.hashFile(incoming)
        try {
            ZipFile(old).use {a -> ZipFile(incoming).use {b ->
                val before=readEdition(old,a);val after=readEdition(incoming,b)
                if(before.packagePath!=after.packagePath || before.spine.size>after.spine.size) throw IOException("Structure différente : comparaison impossible ; livre intact.")
                for(i in before.spine.indices) {
                    val x=before.spine[i];val y=after.spine[i]
                    if(x.id!=y.id || x.path!=y.path || x.media!=y.media) throw IOException("Anciennes sections déplacées ; livre intact.")
                }
                val oldArchive=EpubArchive(old);val newArchive=EpubArchive(incoming)
                val chapters=before.spine.map {it.path}.toSet();val conflicts=mutableListOf<EditionConflict>()
                fun compareResource(path:String,chapter:Boolean) {
                    val x=oldArchive.read(a,path);val y=newArchive.read(b,path)
                    if(hash(x)!=hash(y)) {
                        val pair=if(chapter) excerpts(x,y) else "" to ""
                        conflicts.add(EditionConflict(path,if(chapter) title(path,x) else path.substringAfterLast('/'),chapter,pair.first,pair.second))
                    }
                }
                for(item in before.items.values) {
                    val next=after.items[item.id]
                    if(next==null || item.path!=next.path || item.media!=next.media) throw IOException("Ancienne ressource déplacée ou supprimée ; livre intact.")
                    if(item.id==before.ncx || "nav" in item.properties) continue
                    compareResource(item.path,item.path in chapters)
                }
                val declared=before.items.values.map {it.path}.toSet()
                for(path in before.fileNames) {
                    if(path in declared || path=="mimetype" || path==before.packagePath || path.startsWith("META-INF/")) continue
                    if(path !in after.fileNames) throw IOException("Ancien fichier supprimé ; livre intact.")
                    compareResource(path,false)
                }
                val existing=mutableSetOf<String>();val existingText=mutableSetOf<String>()
                fun remember(bytes:ByteArray) {
                    existing.add(hash(bytes));val plain=text(bytes)
                    if(plain!=null && plain.length>=80) existingText.add(hash(plain.toByteArray(Charsets.UTF_8)))
                }
                for(i in before.spine.indices) {remember(oldArchive.read(a,before.spine[i].path));remember(newArchive.read(b,after.spine[i].path))}
                val added=mutableListOf<String>()
                for(item in after.spine.drop(before.spine.size)) {
                    val data=newArchive.read(b,item.path);val plain=text(data);val normalized=if(plain!=null && plain.length>=80) hash(plain.toByteArray(Charsets.UTF_8)) else null
                    if(!existing.add(hash(data)) || (normalized!=null && !existingText.add(normalized))) throw IOException("Une nouvelle section semble être un doublon ; livre intact.")
                    added.add(title(item.path,data))
                }
                if(ReadingPositionCode.hashFile(old)!=oldHash || ReadingPositionCode.hashFile(incoming)!=newHash) throw IOException("Un EPUB a changé pendant la comparaison.")
                return EditionComparison(oldHash,newHash,after.title,added,conflicts)
            } }
        } catch(e:IOException) {throw e} catch(e:Exception) {throw IOException("Comparaison EPUB impossible ; livres intacts.",e)}
    }
    /** Writes a new file only after all choices and both source hashes have been verified. */
    fun build(old:File,incoming:File,review:EditionComparison,keepOld:Map<String,Boolean>,destination:File) {
        if(destination.exists()) throw IOException("La destination existe déjà ; aucun remplacement effectué.")
        val parent=destination.parentFile ?: throw IOException("Destination invalide.")
        if(!parent.isDirectory) throw IOException("Dossier de destination absent.")
        if(old.canonicalFile==destination.canonicalFile || incoming.canonicalFile==destination.canonicalFile) throw IOException("Destination non sûre.")
        val current=compare(old,incoming)
        if(current!=review) throw IOException("Les EPUB ou la comparaison ont changé ; recommencez.")
        val paths=current.conflicts.map {it.path}.toSet()
        if(keepOld.keys!=paths) throw IOException("Choisissez une version pour chaque modification.")
        if(current.added.isEmpty() && current.conflicts.isEmpty()) throw IOException("Aucune nouveauté détectée.")
        val temp=File(parent,".edition-${UUID.randomUUID()}.tmp")
        try {
            ZipFile(old).use {a -> ZipFile(incoming).use {b ->
                val sourceOld=EpubArchive(old);val sourceNew=EpubArchive(incoming)
                val updated=readEdition(incoming,b)
                FileOutputStream(temp).use {stream ->
                    ZipOutputStream(stream).use {out ->
                        val mime=sourceNew.read(b,"mimetype")
                        val crc=CRC32().apply {update(mime)}
                        val entry=ZipEntry("mimetype").apply {method=ZipEntry.STORED;size=mime.size.toLong();compressedSize=size;this.crc=crc.value}
                        out.putNextEntry(entry);out.write(mime);out.closeEntry()
                        for(path in updated.fileNames) {
                            if(path=="mimetype") continue
                            val bytes=if(keepOld[path]==true) sourceOld.read(a,path) else sourceNew.read(b,path)
                            out.putNextEntry(ZipEntry(path));out.write(bytes);out.closeEntry()
                        }
                        out.finish();out.flush();stream.fd.sync()
                    }
                }
            } }
            if(temp.length() !in 1..MAX_ARCHIVE) throw IOException("Livre produit trop volumineux.")
            EpubArchive(temp).metadata()
            if(ReadingPositionCode.hashFile(old)!=review.oldHash || ReadingPositionCode.hashFile(incoming)!=review.incomingHash) throw IOException("Les EPUB ont changé pendant la construction.")
            if(destination.exists() || !temp.renameTo(destination)) throw IOException("Enregistrement de l’édition impossible.")
        } finally {temp.delete()}
    }
}
