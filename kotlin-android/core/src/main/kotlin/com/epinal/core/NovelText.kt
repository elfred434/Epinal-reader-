package com.epinal.core

import org.jsoup.Jsoup
import java.io.File
import java.io.IOException
import java.math.BigDecimal
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipFile

/** Text conversion and offline chapter lookup for Épinal-generated novel EPUBs. */
object NovelText {
    private val chapterName=Regex("^OEBPS/chapter-([0-9]+(?:\\.[0-9]+)?)\\.xhtml$")
    private fun open(file:File,action:(ZipFile,EpubArchive)->ByteArray):ByteArray {
        if(!file.isFile || file.length() !in 1..50L*1024*1024) throw IOException("Livre absent ou trop volumineux.")
        try {return ZipFile(file).use {zip->val epub=EpubArchive(file);epub.inspect(zip);action(zip,epub)}}
        catch(e:IOException) {throw e} catch(e:Exception) {throw IOException("Lecture du roman impossible.",e)}
    }
    private fun document(bytes:ByteArray):org.jsoup.nodes.Document {
        val text=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
        return Jsoup.parse(text)
    }
    private fun entries(zip:ZipFile):List<Pair<BigDecimal,String>> {
        val entries=zip.entries().asSequence().mapNotNull {entry ->
            if(entry.isDirectory) null else chapterName.matchEntire(entry.name)?.let {BigDecimal(it.groupValues[1]) to entry.name}
        }.sortedBy {it.first}.toList()
        if(entries.isEmpty() || entries.size>4900 || entries.map {it.first.stripTrailingZeros()}.distinct().size!=entries.size) throw IOException("Chapitres du roman introuvables ou ambigus.")
        return entries
    }
    fun chapters(file:File):List<Chapter> {
        val result=mutableListOf<Chapter>()
        open(file) {zip,epub ->
            for((_,path) in entries(zip)) {
                val number=chapterName.matchEntire(path)!!.groupValues[1]
                val doc=document(epub.read(zip,path));val title=doc.selectFirst("body h1")?.text()?.trim().orEmpty().ifBlank {"Chapitre $number"}
                result.add(Chapter(number,title.take(500)))
            }
            byteArrayOf()
        }
        return result
    }
    fun export(file:File):ByteArray = open(file) {zip,epub ->
        val entries=entries(zip)
        val out=java.io.ByteArrayOutputStream()
        for((_,path) in entries) for(element in document(epub.read(zip,path)).select("body h1, body p")) {
            val text=element.text().trim();if(text.isEmpty()) continue
            val bytes=(text+"\n\n").toByteArray(Charsets.UTF_8)
            if(out.size().toLong()+bytes.size>80L*1024*1024) throw IOException("Texte trop volumineux.")
            out.write(bytes)
        }
        if(out.size()==0) throw IOException("Texte vide.")
        out.toByteArray()
    }
    /** Returns safe plain paragraphs from the exact installed chapter, or null if absent. */
    fun chapter(file:File,number:String):List<String>? {
        Chapter(number,"")
        var found=false
        val encoded=open(file) {zip,epub ->
            val name="OEBPS/chapter-$number.xhtml"
            if(zip.getEntry(name)==null) return@open byteArrayOf()
            found=true;epub.read(zip,name)
        }
        if(!found) return null
        return document(encoded).select("body p").map {it.text().trim()}.filter {it.isNotEmpty()}.ifEmpty {null}
    }
}
