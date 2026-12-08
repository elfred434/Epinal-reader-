package com.epinal.core

import org.json.JSONArray
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.DataInputStream

/** Reads Android shared_preferences' historical and current string-list formats without loading arbitrary classes. */
object FlutterStringList {
    private const val prefix="VGhpcyBpcyB0aGUgcHJlZml4IGZvciBhIGxpc3Qu"
    private const val alphabet="ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private const val maxBytes=1024*1024
    private fun base64(input:String):ByteArray {
        val compact=input.filterNot { it==' ' || it=='\r' || it=='\n' || it=='\t' }
        if(compact.length>maxBytes*2 || compact.length%4!=0) throw IOException("Liste Flutter invalide.")
        val out=java.io.ByteArrayOutputStream()
        for(i in compact.indices step 4) {
            val last=i+4==compact.length
            val group=compact.substring(i,i+4)
            val n=group.map { if(it=='=') -1 else alphabet.indexOf(it) }
            if(n[0]<0 || n[1]<0 || (n[2]<0 && group[2]!='=') || (n[3]<0 && group[3]!='=') ||
                (!last && (n[2]<0 || n[3]<0)) || (n[2]<0 && n[3]>=0) ||
                (n[2]<0 && (n[1] and 15) !=0) || (n[3]<0 && n[2]>=0 && (n[2] and 3) !=0))
                throw IOException("Liste Flutter invalide.")
            out.write((n[0] shl 2) or (n[1] shr 4))
            if(n[2]>=0) out.write(((n[1] and 15) shl 4) or (n[2] shr 2))
            if(n[3]>=0) out.write(((n[2] and 3) shl 6) or n[3])
            if(out.size()>maxBytes) throw IOException("Liste Flutter trop volumineuse.")
        }
        return out.toByteArray()
    }
    fun decode(value:Any?):List<String> {
        if(value==null) return emptyList()
        if(value is Set<*>) return checked(value.toList())
        if(value !is String || value.length>2*maxBytes || !value.startsWith(prefix)) throw IOException("Format de liste Flutter non reconnu.")
        try {
            val result:List<*> = if(value.startsWith(prefix+"!")) {
                val array=JSONArray(value.substring(prefix.length+1))
                if(array.length()>10000) throw IOException("Liste Flutter trop volumineuse.")
                (0 until array.length()).map { array.get(it) }
            } else {
                readSerializedArrayList(base64(value.substring(prefix.length)))
            }
            return checked(result)
        } catch(e:IOException) {throw e} catch(e:Exception) {throw IOException("Liste Flutter invalide.",e)}
    }
    // The old plugin serializes a java.util.ArrayList<String>. Parse only that exact
    // wire grammar: never invoke Java object deserialization on preference data.
    private fun readSerializedArrayList(raw:ByteArray):List<String> {
        val header="aced0005737200136a6176612e7574696c2e41727261794c6973747881d21d99c7619d03000149000473697a657870"
        val expected=header.chunked(2).map {it.toInt(16).toByte()}.toByteArray()
        val input=DataInputStream(ByteArrayInputStream(raw))
        val actual=ByteArray(expected.size);input.readFully(actual)
        if(!actual.contentEquals(expected)) throw IOException("Structure de liste Flutter inconnue.")
        val count=input.readInt()
        if(count !in 0..10000 || input.readUnsignedByte()!=0x77 || input.readUnsignedByte()!=4 || input.readInt()!=count)
            throw IOException("Liste Flutter invalide.")
        val strings=mutableListOf<String>()
        val handles=mutableMapOf<Int,String>()
        var nextHandle=0x7e0002
        repeat(count) {
            val value=when(input.readUnsignedByte()) {
                0x74 -> input.readUTF().also {
                    if(it.length>10000) throw IOException("Élément Flutter trop long.")
                    handles[nextHandle++]=it
                }
                0x71 -> handles[input.readInt()] ?: throw IOException("Référence Flutter invalide.")
                else -> throw IOException("Élément Flutter non pris en charge.")
            }
            strings.add(value)
        }
        if(input.readUnsignedByte()!=0x78 || input.read()!=-1) throw IOException("Fin de liste Flutter invalide.")
        return strings
    }
    private fun checked(items:List<*>):List<String> {
        if(items.size>10000 || items.any {it !is String || it.length>10000}) throw IOException("Liste Flutter invalide.")
        return items.map {it as String}
    }
}
