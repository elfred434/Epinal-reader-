package com.epinal.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.math.BigDecimal
import java.util.UUID

data class NovelProgressState(val categories:Map<String,String>,val reads:Map<String,Set<String>>,val saved:List<Novel>,val history:List<NovelHistory>)
data class NovelHistory(val slug:String,val title:String,val author:String,val chapter:String,val number:String,val readAt:Long)

/** Atomic Kotlin overlay seeded from Flutter's preferences without changing them. */
class NovelProgressStore(private val file:File) {
    companion object {
        private val lock=Any()
        val categories=setOf("","favorite","reading","plan","finished")
        private val chapterPattern=Regex("^[0-9]{1,8}(?:\\.[0-9]{1,10})?$")
    }
    private fun novel(o:JSONObject):Novel {
        val slug=NovelApi.validSlug(o.getString("slug"));val title=o.getString("title")
        if(title.length>300) throw IOException("Titre trop long.")
        return Novel(slug,title,o.optString("author","").take(300),o.optString("description","").take(10000),
            o.optInt("chapterCount",0).coerceAtLeast(0),o.optString("coverImageUrl","").take(2000))
    }
    private fun validate(o:JSONObject):NovelProgressState {
        if(o.getInt("version")!=1) throw IOException("Version de progression non prise en charge.")
        val cats=o.getJSONObject("categories");val read=o.getJSONObject("read");val saved=o.getJSONArray("saved");val hist=o.getJSONArray("history")
        if(cats.length()>5000 || read.length()>5000 || saved.length()>5000 || hist.length()>1000) throw IOException("Progression trop volumineuse.")
        val categoryMap=linkedMapOf<String,String>()
        for(key in cats.keys()) {NovelApi.validSlug(key);val c=cats.getString(key);if(c !in categories) throw IOException("Catégorie de roman invalide.");categoryMap[key]=c}
        val readMap=linkedMapOf<String,Set<String>>()
        for(key in read.keys()) {
            NovelApi.validSlug(key);val values=read.getJSONArray(key);if(values.length()>4900) throw IOException("Trop de chapitres lus.")
            val list=(0 until values.length()).map {values.getString(it)}
            if(list.any {!chapterPattern.matches(it) || BigDecimal(it)>BigDecimal("10000000")}) throw IOException("Numéro de chapitre invalide.")
            readMap[key]=list.toSet()
        }
        val books=(0 until saved.length()).map {novel(saved.getJSONObject(it))}
        if(books.map {it.slug}.distinct().size!=books.size) throw IOException("Romans enregistrés en double.")
        val history=(0 until hist.length()).map {i ->
            val e=hist.getJSONObject(i);val number=NovelApi.number(e.get("number"));val title=e.getString("title");val chapter=e.getString("chapter")
            if(title.length>300 || chapter.length>500 || !chapterPattern.matches(number)) throw IOException("Historique invalide.")
            NovelHistory(NovelApi.validSlug(e.getString("slug")),title,e.optString("author","").take(300),chapter,number,e.optLong("readAt",0))
        }
        return NovelProgressState(categoryMap,readMap,books,history)
    }
    private fun seed(prefs:Map<String,*>):JSONObject {
        val cats=JSONObject();val reads=JSONObject()
        for((key,value) in prefs) {
            when {
                key.startsWith("flutter.novelreader.category.") -> {
                    val slug=key.removePrefix("flutter.novelreader.category.");NovelApi.validSlug(slug)
                    if(value !is String || value !in categories) throw IOException("Catégorie Flutter invalide ; données conservées.")
                    cats.put(slug,value)
                }
                key.startsWith("flutter.novelreader.read.") -> {
                    val slug=key.removePrefix("flutter.novelreader.read.");NovelApi.validSlug(slug)
                    reads.put(slug,JSONArray(FlutterStringList.decode(value)))
                }
            }
        }
        fun array(key:String):JSONArray {
            val v=prefs[key] ?: return JSONArray()
            if(v !is String || v.length>10*1024*1024) throw IOException("Progression Flutter illisible ; données conservées.")
            return JSONArray(v)
        }
        return JSONObject().put("version",1).put("categories",cats).put("read",reads)
            .put("saved",array("flutter.novelreader.saved.v1")).put("history",array("flutter.novelreader.history.v1"))
    }
    private fun load(prefs:Map<String,*>):JSONObject {
        try {
            val o=if(file.exists()) {
                if(!file.isFile || file.length()>20L*1024*1024) throw IOException("Progression illisible ; données conservées.")
                JSONObject(file.readText(Charsets.UTF_8))
            } else seed(prefs)
            validate(o);return o
        } catch(e:IOException) {throw e} catch(e:Exception) {throw IOException("Progression illisible ; aucune modification effectuée.",e)}
    }
    private fun write(o:JSONObject) {
        validate(o);val data=o.toString().toByteArray(Charsets.UTF_8)
        if(data.size>20*1024*1024) throw IOException("Progression trop volumineuse.")
        val parent=file.parentFile ?: throw IOException("Dossier inaccessible.")
        if(!parent.isDirectory && !parent.mkdirs()) throw IOException("Dossier inaccessible.")
        val stage=File(parent,".novel-progress-${UUID.randomUUID()}.tmp")
        try {FileOutputStream(stage).use {it.write(data);it.flush();it.fd.sync()};if(!stage.renameTo(file)) throw IOException("Enregistrement impossible.")}
        finally {stage.delete()}
    }
    fun state(prefs:Map<String,*> = emptyMap<String,Any>()):NovelProgressState = synchronized(lock) {validate(load(prefs))}
    fun classify(book:Novel,category:String,prefs:Map<String,*> = emptyMap<String,Any>()):NovelProgressState = synchronized(lock) {
        NovelApi.validSlug(book.slug);if(category !in categories || book.title.length>300 || book.author.length>300 || book.description.length>10000 || book.coverUrl.length>2000 || book.chapterCount<0) throw IOException("Roman ou catégorie invalide.")
        val o=load(prefs);o.getJSONObject("categories").put(book.slug,category)
        val old=o.getJSONArray("saved");val books=JSONArray()
        if(category.isNotEmpty()) {
            val existing=(0 until old.length()).map {old.getJSONObject(it)}.firstOrNull {it.getString("slug")==book.slug}
            books.put((existing ?: JSONObject()).put("slug",book.slug).put("title",book.title).put("author",book.author)
                .put("description",book.description).put("chapterCount",book.chapterCount).put("coverImageUrl",book.coverUrl))
        }
        for(i in 0 until old.length()) {val b=old.getJSONObject(i);if(b.getString("slug")!=book.slug) books.put(b)}
        o.put("saved",books);write(o);validate(o)
    }
    fun setRead(book:Novel,chapter:Chapter,value:Boolean,now:Long,prefs:Map<String,*> = emptyMap<String,Any>()):NovelProgressState = synchronized(lock) {
        NovelApi.validSlug(book.slug);if(book.title.length>300 || chapter.title.length>500 || now<0 || !chapterPattern.matches(chapter.number)) throw IOException("Historique invalide.")
        val o=load(prefs);val reads=o.getJSONObject("read");val prior=reads.optJSONArray(book.slug) ?: JSONArray();val list=linkedSetOf<String>()
        for(i in 0 until prior.length()) list.add(prior.getString(i))
        val canonical=NovelApi.number(chapter.number)
        list.removeAll {NovelApi.number(it)==canonical}
        if(value) list.add(chapter.number)
        reads.put(book.slug,JSONArray(list))
        val old=o.getJSONArray("history");val next=JSONArray()
        if(value) next.put(JSONObject().put("slug",book.slug).put("title",book.title).put("author",book.author.take(300)).put("cover",book.coverUrl.take(2000)).put("number",BigDecimal(chapter.number)).put("chapter",chapter.title).put("readAt",now))
        for(i in 0 until old.length()) {
            val row=old.getJSONObject(i)
            if(row.getString("slug")==book.slug && NovelApi.number(row.get("number"))==NovelApi.number(chapter.number)) continue
            if(next.length()<1000) next.put(row)
        }
        o.put("history",next);write(o);validate(o)
    }
    /** Compatible with epinal-novelreader-1; the EPUB library is not included. */
    fun exportBackup(prefs:Map<String,*> = emptyMap<String,Any>()):String = synchronized(lock) {
        val o=load(prefs);val books=JSONArray();val old=o.getJSONArray("saved")
        for(i in 0 until old.length()) {
            val copy=JSONObject(old.getJSONObject(i).toString())
            copy.put("cover",copy.optString("coverImageUrl", ""));books.put(copy)
        }
        JSONObject().put("format","epinal-novelreader-1").put("novels",books)
            .put("history",o.getJSONArray("history")).put("read",o.getJSONObject("read"))
            .put("categories",o.getJSONObject("categories")).toString()
    }
    /** Validate first, then merge in one atomic commit; existing categories take priority. */
    fun restoreBackup(text:String,prefs:Map<String,*> = emptyMap<String,Any>()):NovelProgressState = synchronized(lock) {
        try {
            if(text.toByteArray(Charsets.UTF_8).size>2*1024*1024) throw IOException("Sauvegarde trop volumineuse.")
            val source=JSONObject(text)
            if(source.optString("format")!="epinal-novelreader-1" && source.opt("novels") !is JSONArray) throw IOException("Sauvegarde non reconnue.")
            fun obj(name:String):JSONObject {
                val x=source.opt(name);if(x==null || x==JSONObject.NULL) return JSONObject()
                return x as? JSONObject ?: throw IOException("Champ $name invalide.")
            }
            fun array(name:String):JSONArray {
                val x=source.opt(name);if(x==null || x==JSONObject.NULL) return JSONArray()
                return x as? JSONArray ?: throw IOException("Champ $name invalide.")
            }
            val importedCats=obj("categories");val importedReads=obj("read");val externalBooks=array("novels");val importedHistory=array("history");val books=JSONArray()
            if(externalBooks.length()>5000 || importedHistory.length()>1000) throw IOException("Sauvegarde trop volumineuse.")
            for(i in 0 until externalBooks.length()) {
                val external=externalBooks.getJSONObject(i);val copy=JSONObject(external.toString())
                if(external.opt("slug") !is String || external.opt("title") !is String) throw IOException("Roman invalide.")
                val slug=NovelApi.validSlug(external.getString("slug"))
                copy.put("chapterCount",external.optInt("chapterCount",external.optInt("totalChapters",0)))
                copy.put("coverImageUrl",external.optString("cover",external.optString("coverImageUrl","")))
                novel(copy);books.put(copy)
                val last=external.opt("lastReadChapter")
                if(last is Number) {
                    val number=NovelApi.number(last);if(!chapterPattern.matches(number)) throw IOException("Chapitre invalide.")
                    val existing=importedReads.optJSONArray(slug) ?: JSONArray().also {importedReads.put(slug,it)}
                    existing.put(number)
                    importedHistory.put(JSONObject().put("slug",slug).put("title",external.getString("title"))
                        .put("author",external.optString("author","").take(300)).put("number",last)
                        .put("chapter","Chapitre $number").put("readAt",external.optLong("lastReadAt",0)))
                }
            }
            for(key in importedCats.keys()) if(importedCats.opt(key) !is String) throw IOException("Catégorie invalide.")
            for(key in importedReads.keys()) {
                val a=importedReads.opt(key) as? JSONArray ?: throw IOException("Progression invalide.")
                for(i in 0 until a.length()) if(a.opt(i) !is String) throw IOException("Progression invalide.")
            }
            for(i in 0 until importedHistory.length()) if(importedHistory.getJSONObject(i).opt("number") !is Number) throw IOException("Historique invalide.")
            val candidate=JSONObject().put("version",1).put("categories",importedCats).put("read",importedReads).put("saved",books).put("history",importedHistory)
            validate(candidate)
            val target=load(prefs);val cats=target.getJSONObject("categories")
            for(key in importedCats.keys()) if(!cats.has(key)) cats.put(key,importedCats.getString(key))
            val reads=target.getJSONObject("read")
            for(key in importedReads.keys()) {
                val combined=linkedSetOf<String>();val a=reads.optJSONArray(key) ?: JSONArray();val b=importedReads.getJSONArray(key)
                for(i in 0 until a.length()) combined.add(a.getString(i))
                for(i in 0 until b.length()) combined.add(b.getString(i))
                reads.put(key,JSONArray(combined))
            }
            val saved=target.getJSONArray("saved");val seen=(0 until saved.length()).map {saved.getJSONObject(it).getString("slug")}.toMutableSet()
            for(i in 0 until books.length()) {val book=books.getJSONObject(i);if(seen.add(book.getString("slug"))) saved.put(book)}
            val history=target.getJSONArray("history");val rows=mutableListOf<JSONObject>();val seenHistory=mutableSetOf<String>()
            for(array in listOf(history,importedHistory)) for(i in 0 until array.length()) {
                val row=array.getJSONObject(i);val key=row.getString("slug")+":"+NovelApi.number(row.get("number"))
                if(seenHistory.add(key)) rows.add(row)
            }
            rows.sortByDescending {it.optLong("readAt",0)};target.put("history",JSONArray(rows.take(1000)))
            write(target);validate(target)
        } catch(e:IOException) {throw e} catch(e:Exception) {throw IOException("Sauvegarde invalide ; aucune modification effectuée.",e)}
    }

}
