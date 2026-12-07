package com.epinal.core

import java.util.Locale

/** Matches the Flutter table-of-contents search folding, without changing EPUB labels. */
object ChapterSearch {
    fun normalize(input:String):String {
        val groups=mapOf('a' to "àáâäãåā",'e' to "èéêëē",'i' to "ìíîïī",'o' to "òóôöõøō",'u' to "ùúûüū",'y' to "ýÿ",'c' to "ç",'n' to "ñ")
        val result=StringBuilder()
        for(c in input.lowercase(Locale.ROOT).trim()) {
            when {
                c=='œ' -> result.append("oe")
                c=='æ' -> result.append("ae")
                c in '\u0300'..'\u036f' -> Unit
                else -> result.append(groups.entries.firstOrNull {c in it.value}?.key ?: c)
            }
        }
        return result.toString().replace(Regex("\\s+")," ")
    }
}
