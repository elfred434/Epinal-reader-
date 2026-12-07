package com.epinal.core

import java.util.Locale

/** Portable name matching the Flutter EPUB export's safety rules. */
object BookExportName {
    fun fromTitle(title:String):String {
        var name=title.replace(Regex("[\\x00-\\x1f\\x7f/\\\\:*?\"<>|]")," ").replace(Regex("\\s+")," ").trim()
        if(name.lowercase(Locale.ROOT).endsWith(".epub")) name=name.dropLast(5).trim()
        name=name.trim {it=='.' || it==' '}
        if(name.isEmpty()) name="Livre"
        if(Regex("^(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(\\..*)?$",RegexOption.IGNORE_CASE).matches(name)) name="Livre $name"
        if(name.codePointCount(0,name.length)>80) name=name.substring(0,name.offsetByCodePoints(0,80)).trim()
        return "$name.epub"
    }
}
