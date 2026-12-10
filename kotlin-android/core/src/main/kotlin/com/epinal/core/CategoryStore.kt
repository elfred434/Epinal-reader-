package com.epinal.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.UUID

data class CategorySeed(val names:List<String>,val books:Map<String,List<String>>)
data class CategoryState(val names:List<String>,val books:Map<String,List<String>>,val seeded:Boolean)

/** A separate, atomic Kotlin overlay. Flutter's snapshot and preferences are never modified. */
class CategoryStore(private val file:File) {
    companion object {private val lock=Any()}
    private fun key(id:String) {if(!Regex("^(legacy:[A-Za-z0-9-]{1,128}|native:[a-f0-9]{64})$").matches(id)) throw IOException("Identité de livre invalide.")}
    private fun validState(s:CategoryState):CategoryState {
        if(s.names.size>10000 || s.names.any {it.isBlank() || it.length>10000} || s.names.distinct().size!=s.names.size || s.books.size>50000)
            throw IOException("Catégories invalides : données conservées.")
        s.books.forEach { (id,names)->
            key(id)
            if(names.distinct().size!=names.size || names.any {it !in s.names}) throw IOException("Classement invalide : données conservées.")
        }
        return s
    }
    private fun read():CategoryState {
        if(!file.exists()) return CategoryState(emptyList(),emptyMap(),false)
        if(!file.isFile || file.length()>20L*1024*1024) throw IOException("Fichier de catégories invalide.")
        try {
            val o=JSONObject(file.readText(Charsets.UTF_8));if(o.getInt("version")!=1) throw IOException("Version de catégories non prise en charge.")
            val a=o.getJSONArray("names");val names=(0 until a.length()).map {a.getString(it)}
            val b=o.getJSONObject("books");val books=mutableMapOf<String,List<String>>()
            for(id in b.keys()) {val c=b.getJSONArray(id);books[id]=(0 until c.length()).map {c.getString(it)}}
            return validState(CategoryState(names,books,o.getBoolean("seeded")))
        } catch(e:IOException) {throw e} catch(e:Exception) {throw IOException("Catégories illisibles : aucune modification effectuée.",e)}
    }
    private fun merged(seed:CategorySeed?):CategoryState {
        val s=read()
        if(seed==null || s.seeded) return s
        val names=s.names.toMutableList();val books=s.books.toMutableMap()
        for(n in seed.names) if(n !in names) names.add(n)
        for((id,assigned) in seed.books) {
            key(id)
            if(id !in books) {for(n in assigned) if(n !in names) names.add(n);books[id]=assigned.distinct()}
        }
        return validState(CategoryState(names,books,true))
    }
    fun state(seed:CategorySeed?=null):CategoryState = synchronized(lock) {merged(seed)}
    /** Drops one book's assignment while keeping category names; a no-op when absent. */
    fun unassign(identity:String):CategoryState = synchronized(lock) {
        key(identity)
        val s=read()
        if(identity !in s.books) return@synchronized s
        s.copy(books=s.books - identity).also {save(it)}
    }
    private fun save(s:CategoryState) {
        validState(s)
        val parent=file.parentFile ?: throw IOException("Dossier de catégories introuvable.")
        if(!parent.exists() && !parent.mkdirs()) throw IOException("Dossier de catégories inaccessible.")
        val bookJson=JSONObject();s.books.toSortedMap().forEach {(id,names)->bookJson.put(id,JSONArray(names))}
        val content=JSONObject().put("version",1).put("seeded",s.seeded).put("names",JSONArray(s.names)).put("books",bookJson).toString().toByteArray(Charsets.UTF_8)
        if(content.size>20*1024*1024) throw IOException("Catégories trop volumineuses.")
        val temp=File(parent,".categories-${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(temp).use {it.write(content);it.flush();it.fd.sync()}
            if(!temp.renameTo(file)) throw IOException("Enregistrement des catégories impossible.")
        } finally {temp.delete()}
    }
    private fun name(raw:String,names:List<String>,except:String?=null):String {
        val clean=raw.trim().replace(Regex("\\s+")," ")
        if(clean.isEmpty() || clean.length>40) throw IOException("Le nom doit contenir entre 1 et 40 caractères.")
        if(names.any {it!=except && it.lowercase(Locale.ROOT)==clean.lowercase(Locale.ROOT)}) throw IOException("Cette catégorie existe déjà.")
        return clean
    }
    private fun sorted(names:List<String>)=names.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) {it})
    fun create(raw:String,seed:CategorySeed?=null):CategoryState = synchronized(lock) {
        val s=merged(seed);val n=name(raw,s.names)
        s.copy(names=sorted(s.names+n)).also {save(it)}
    }
    fun rename(old:String,raw:String,seed:CategorySeed?=null):CategoryState = synchronized(lock) {
        val s=merged(seed);if(old !in s.names) throw IOException("Catégorie introuvable.")
        val n=name(raw,s.names,old)
        val books=s.books.mapValues {(_,v)->v.map {if(it==old)n else it}.distinct()}
        s.copy(names=sorted(s.names.map {if(it==old)n else it}),books=books).also {save(it)}
    }
    fun delete(old:String,seed:CategorySeed?=null):CategoryState = synchronized(lock) {
        val s=merged(seed);if(old !in s.names) throw IOException("Catégorie introuvable.")
        s.copy(names=s.names.filter {it!=old},books=s.books.mapValues {(_,v)->v.filter {it!=old}}).also {save(it)}
    }
    fun classify(id:String,selected:Set<String>,seed:CategorySeed?=null):CategoryState = synchronized(lock) {
        key(id);val s=merged(seed)
        if(selected.any {it !in s.names}) throw IOException("Catégorie introuvable.")
        s.copy(books=s.books+(id to s.names.filter {it in selected})).also {save(it)}
    }
}
