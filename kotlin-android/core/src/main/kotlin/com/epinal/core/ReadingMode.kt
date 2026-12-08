package com.epinal.core

/** Names match Flutter's reader.mode values. */
enum class ReadingMode(val label:String) {
    leftToRight("De gauche à droite"),
    rightToLeft("De droite à gauche"),
    vertical("Vertical, page par page"),
    longStrip("Défilement continu"),
    flipBook("Livre animé");

    companion object {
        fun fromStorage(value:String?):ReadingMode = entries.firstOrNull {it.name==value} ?: longStrip
    }
    /** Mirrors Flutter's normalized swipe thresholds. */
    fun turnForSwipe(dx:Double,dy:Double):PageTurn? {
        if(!dx.isFinite() || !dy.isFinite() || this==longStrip) return null
        if(this==vertical) {
            if(kotlin.math.abs(dy)<.12 || kotlin.math.abs(dy)<kotlin.math.abs(dx)*1.3) return null
            return if(dy<0) PageTurn.NEXT else PageTurn.PREVIOUS
        }
        if(kotlin.math.abs(dx)<.12 || kotlin.math.abs(dx)<kotlin.math.abs(dy)*1.3) return null
        val next=if(this==rightToLeft) dx>0 else dx<0
        return if(next) PageTurn.NEXT else PageTurn.PREVIOUS
    }
}
enum class PageTurn { PREVIOUS, NEXT }
