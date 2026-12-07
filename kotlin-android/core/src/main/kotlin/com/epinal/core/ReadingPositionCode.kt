package com.epinal.core

import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest

/** Portable Flutter EPINAL1 position. This codec never writes a reading position. */
data class ReadingPositionCode(val epubHash:String, val cfi:String, val progress:Double) {
    private fun validate() {
        if (!Regex("^[a-f0-9]{64}$").matches(epubHash) || cfi.length>4096 ||
            !cfi.startsWith("epubcfi(") || !cfi.endsWith(")") ||
            cfi.any { it.code<32 || it.code==127 } || !progress.isFinite() || progress<0 || progress>1)
            throw IOException("Position de lecture invalide.")
    }
    fun encode():String {
        validate()
        // JSON member ordering and escaping do not affect interchange: checksum covers encoded bytes.
        val value=JSONObject().put("h",epubHash).put("c",cfi).put("p",progress).toString()
        val payload=base64Encode(value.toByteArray(Charsets.UTF_8))
        val body="EPINAL1.$payload"
        return (body+"."+sha(body.toByteArray(Charsets.UTF_8)).substring(0,12)).also {
            if(it.length>12000) throw IOException("Code de lecture trop long.")
        }
    }
    /** The hash is streamed from the actual EPUB rather than trusted from metadata. */
    fun verifyFile(epub:File):ReadingPositionCode {
        if(!epub.isFile) throw IOException("Fichier EPUB introuvable.")
        val digest=MessageDigest.getInstance("SHA-256")
        epub.inputStream().use { input ->
            val buffer=ByteArray(8192)
            while(true) {val n=input.read(buffer);if(n<0)break;digest.update(buffer,0,n)}
        }
        if(hex(digest.digest())!=epubHash) throw IOException("Ce code ne correspond pas à cette édition EPUB.")
        return this
    }
    companion object {
        private const val ALPHABET="ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        private fun hex(bytes:ByteArray)=bytes.joinToString(""){"%02x".format(it.toInt() and 255)}
        private fun sha(bytes:ByteArray)=hex(MessageDigest.getInstance("SHA-256").digest(bytes))
        fun hashFile(file:File):String {
            if(!file.isFile) throw IOException("Fichier EPUB introuvable.")
            val d=MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input -> val b=ByteArray(8192);while(true) {val n=input.read(b);if(n<0)break;d.update(b,0,n)} }
            return hex(d.digest())
        }
        private fun base64Encode(bytes:ByteArray):String {
            val out=StringBuilder((bytes.size*4+2)/3);var i=0
            while(i<bytes.size) {
                val a=bytes[i++].toInt() and 255
                val b=if(i<bytes.size) bytes[i++].toInt() and 255 else -1
                val c=if(i<bytes.size) bytes[i++].toInt() and 255 else -1
                out.append(ALPHABET[a shr 2]);out.append(ALPHABET[((a and 3) shl 4) or (if(b<0) 0 else b shr 4)])
                if(b>=0) out.append(ALPHABET[((b and 15) shl 2) or (if(c<0) 0 else c shr 6)])
                if(c>=0) out.append(ALPHABET[c and 63])
            }
            return out.toString()
        }
        private fun base64Decode(s:String):ByteArray {
            if(s.length%4==1) throw IOException("Code de lecture invalide.")
            val out=java.io.ByteArrayOutputStream();var value=0;var bits=0
            for(c in s) {
                val n=ALPHABET.indexOf(c);if(n<0) throw IOException("Code de lecture invalide.")
                value=(value shl 6) or n;bits+=6
                if(bits>=8) {bits-=8;out.write((value shr bits) and 255);value=value and ((1 shl bits)-1)}
            }
            if(value!=0) throw IOException("Code de lecture invalide.")
            return out.toByteArray()
        }
        fun decode(raw:String):ReadingPositionCode {
            if(raw.length>12000) throw IOException("Code de lecture trop long.")
            val input=raw.replace(Regex("\\s+"),"")
            val parts=input.split('.')
            if(parts.size!=3 || parts[0]!="EPINAL1" || !Regex("^[A-Za-z0-9_-]+$").matches(parts[1]) || !Regex("^[a-f0-9]{12}$").matches(parts[2]))
                throw IOException("Code de lecture invalide.")
            val sum=sha((parts[0]+"."+parts[1]).toByteArray(Charsets.UTF_8)).substring(0,12)
            if(sum!=parts[2]) throw IOException("Code incomplet ou modifié.")
            try {
                val json=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(base64Decode(parts[1]))).toString()
                val value=JSONObject(json)
                val hash=value.get("h") as? String ?: throw IOException("Code de lecture invalide.")
                val cfi=value.get("c") as? String ?: throw IOException("Code de lecture invalide.")
                val progress=(value.get("p") as? Number)?.toDouble() ?: throw IOException("Code de lecture invalide.")
                return ReadingPositionCode(hash,cfi,progress).also {it.validate()}
            } catch(e:IOException) {throw e} catch(e:Exception) {throw IOException("Code de lecture invalide.",e)}
        }
    }
}
