package com.epinal.reader

import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.epinal.core.FlutterStringList
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.ObjectOutputStream

@RunWith(AndroidJUnit4::class)
class FlutterPreferencesDeviceTest {
    @Test fun readsTheActualAndroidSharedPreferencesLegacyListEncoding() {
        val expected= arrayListOf("Romans", "Études", "Voyage 🌍", "Romans")
        val bytes=ByteArrayOutputStream()
        ObjectOutputStream(bytes).use {it.writeObject(expected)}
        val value="VGhpcyBpcyB0aGUgcHJlZml4IGZvciBhIGxpc3Qu"+Base64.encodeToString(bytes.toByteArray(),Base64.DEFAULT)
        assertEquals(expected,FlutterStringList.decode(value))
    }
}
