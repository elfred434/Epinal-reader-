package com.epinal.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** Keeps Flutter entries immutable; deleted or edited originals are hidden only in the Kotlin overlay. */
data class AnnotationRef(val original:Boolean,val index:Int,val value:JSONObject)
data class AnnotationChange(val nativeJson:String,val hiddenJson:String)
class AnnotationOverlay(legacyJson:String?,nativeJson:String?,hiddenJson:String?) {
    private fun array(raw:String?):JSONArray {
        if(raw==null || raw.isBlank()) return JSONArray()
        if(raw.length>10*1024*1024) throw IOException("Annotations trop volumineuses.")
        try {return JSONArray(raw)} catch(e:Exception) {throw IOException("Annotations illisibles ; données conservées.",e)}
    }
    private val legacy=array(legacyJson)
    private val native=array(nativeJson)
    private val hidden=mutableSetOf<Int>()
    init {
        if(legacy.length()>10000 || native.length()>10000) throw IOException("Trop d’annotations.")
        val a=array(hiddenJson)
        for(i in 0 until a.length()) {
            val x=a.opt(i)
            if(x !is Number || x.toDouble()!=x.toInt().toDouble() || x.toInt() !in 0 until legacy.length() || !hidden.add(x.toInt()))
                throw IOException("Journal d’annotations invalide ; données conservées.")
        }
        // Do not skip malformed records when performing a write.
        for(a in listOf(legacy,native)) for(i in 0 until a.length()) if(a.opt(i) !is JSONObject) throw IOException("Annotation invalide ; données conservées.")
    }
    fun visible():List<AnnotationRef> = (0 until legacy.length()).filter {it !in hidden}.map {AnnotationRef(true,it,legacy.getJSONObject(it))} +
        (0 until native.length()).map {AnnotationRef(false,it,native.getJSONObject(it))}
    private fun output(nativeItems:List<JSONObject>,hiddenItems:Set<Int>):AnnotationChange = AnnotationChange(
        JSONArray(nativeItems).toString(),JSONArray(hiddenItems.sorted()).toString())
    private fun nativeItems():MutableList<JSONObject> = (0 until native.length()).map {native.getJSONObject(it)}.toMutableList()
    private fun requireRef(ref:AnnotationRef) {
        val array=if(ref.original) legacy else native
        if(ref.index !in 0 until array.length() || (ref.original && ref.index in hidden) || array.getJSONObject(ref.index).toString()!=ref.value.toString())
            throw IOException("Cette annotation a changé ; recommencez.")
    }
    fun remove(ref:AnnotationRef):AnnotationChange {
        requireRef(ref);val values=nativeItems();val removed=hidden.toMutableSet()
        if(ref.original) removed.add(ref.index) else values.removeAt(ref.index)
        return output(values,removed)
    }
    fun editNote(ref:AnnotationRef,note:String):AnnotationChange {
        requireRef(ref);if(note.length>5000) throw IOException("Note trop longue.")
        val values=nativeItems();val removed=hidden.toMutableSet()
        val replacement=JSONObject(ref.value.toString()).put("note",note)
        if(ref.original) {if(values.size>=10000) throw IOException("Trop d’annotations.");removed.add(ref.index);values.add(replacement)}
        else values[ref.index]=replacement
        return output(values,removed)
    }
    fun append(value:JSONObject):AnnotationChange {
        if(native.length()>=10000) throw IOException("Trop d’annotations.")
        val values=nativeItems();values.add(JSONObject(value.toString()))
        return output(values,hidden)
    }
}
