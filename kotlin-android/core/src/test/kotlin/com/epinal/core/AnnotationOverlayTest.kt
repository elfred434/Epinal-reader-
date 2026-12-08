package com.epinal.core

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AnnotationOverlayTest {
    @Test fun editingFlutterNotePreservesOriginalAndUnknownFields() {
        val original="""[{"cfi":"epubcfi(/6/2!/4/2)","text":"Passage","note":"Ancienne","custom":42}]"""
        val overlay=AnnotationOverlay(original,null,null)
        val change=overlay.editNote(overlay.visible().single(),"Nouvelle")
        assertEquals("Ancienne",JSONObject(org.json.JSONArray(original).getJSONObject(0).toString()).getString("note"))
        val saved=AnnotationOverlay(original,change.nativeJson,change.hiddenJson)
        assertEquals(1,saved.visible().size)
        assertEquals("Nouvelle",saved.visible().single().value.getString("note"))
        assertEquals(42,saved.visible().single().value.getInt("custom"))
        val deleted=saved.remove(saved.visible().single())
        assertTrue(AnnotationOverlay(original,deleted.nativeJson,deleted.hiddenJson).visible().isEmpty())
    }
    @Test fun corruptedOrStaleDataIsNeverSilentlyOverwritten() {
        for((native,hidden) in listOf("broken" to null,"" to null,"[1]" to null,"[]" to "[9]")) {
            try {AnnotationOverlay("[]",native,hidden);fail()} catch(_:java.io.IOException) {}
        }
        val old=AnnotationOverlay("[]","[{\"cfi\":\"one\"}]",null)
        val ref=old.visible().single()
        try {AnnotationOverlay("[]","[{\"cfi\":\"different\"}]",null).remove(ref);fail()} catch(_:java.io.IOException) {}
    }
}
