package com.epinal.core

import org.junit.Test
import org.junit.Assert.*
import java.io.ByteArrayOutputStream
import java.io.ObjectOutputStream
import java.util.Base64

class FlutterStringListTest {
    private val prefix="VGhpcyBpcyB0aGUgcHJlZml4IGZvciBhIGxpc3Qu"
    private fun serialized(value:Any):String {
        val out=ByteArrayOutputStream();ObjectOutputStream(out).use {it.writeObject(value)}
        return prefix+Base64.getMimeEncoder(76,byteArrayOf(10)).encodeToString(out.toByteArray())
    }
    @Test fun readsFlutterLegacySerializedAndJsonLists() {
        val expected=listOf("Romans","Études", "Voyage 🌍")
        assertEquals(expected,FlutterStringList.decode(serialized(ArrayList(expected))))
        assertEquals(expected,FlutterStringList.decode(prefix+"![\"Romans\",\"Études\",\"Voyage 🌍\"]"))
        assertEquals(emptyList<String>(),FlutterStringList.decode(null))
    }
    @Test fun rejectsUntrustedObjectsAndBrokenLists() {
        for(value in listOf(serialized(java.util.Date()),serialized(arrayListOf<Any>("ok",7)),prefix+"![\"ok\",4]",prefix+"???=", "[\"not a list prefix\"]")) {
            try {FlutterStringList.decode(value);fail("La liste malformée doit être refusée : $value") } catch(_:java.io.IOException) {}
        }
    }
}
