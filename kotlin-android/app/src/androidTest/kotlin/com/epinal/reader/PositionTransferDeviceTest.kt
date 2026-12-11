package com.epinal.reader

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.epinal.core.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.regex.Pattern

@RunWith(AndroidJUnit4::class)
class PositionTransferDeviceTest {
    @Test fun appliesVerifiedPositionToTheSameBook() {
        val ctx=ApplicationProvider.getApplicationContext<Context>();val root=File(ctx.filesDir,"native-library")
        assertFalse(root.exists())
        val prefs=ctx.getSharedPreferences("experimental-cfi-reader",Context.MODE_PRIVATE)
        var key=""
        try {
            val chapters=listOf(Chapter("1","Un"),Chapter("2","Deux"))
            val bytes=EpubBuilder.build(Novel("transfer","Transfert","Auteur","",2),CollectedNovel(chapters,mapOf("1" to listOf("Texte du premier chapitre"),"2" to listOf("Le second chapitre"))))
            val lib=NativeLibrary(root);val book=lib.import(bytes.inputStream());key="native.${book.id}"
            val target="epubcfi(/6/4!/4/4/1:2)"
            val code=ReadingPositionCode(book.id,target,0.65).encode()
            val device=UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            fun click(text:String) {val item=device.wait(Until.findObject(By.text(Pattern.compile("^"+Pattern.quote(text)+"$",Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE))),30000);assertNotNull("Texte introuvable : $text",item);item.click()}
            ActivityScenario.launch<CfiReaderActivity>(Intent(ctx,CfiReaderActivity::class.java).putExtra("bookId",book.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)).use {
                assertNotNull("Lecteur non prêt",device.wait(Until.findObject(By.textContains("expérimental · ouvert")),90000))
                click("Transférer la position");click("Utiliser un code")
                val field=device.wait(Until.findObject(By.clazz("android.widget.EditText")),10000);assertNotNull(field);field.text=code
                click("Vérifier");click("Appliquer")
                val deadline=SystemClock.uptimeMillis()+30000
                while(SystemClock.uptimeMillis()<deadline && prefs.getString("$key.progress",null)!="0.65") SystemClock.sleep(100)
                assertEquals("0.65",prefs.getString("$key.progress",null))
                assertNotNull(prefs.getString("$key.cfi",null))
            }
            assertArrayEquals(bytes,lib.file(book).readBytes())
        } finally {
            root.deleteRecursively()
            if(key.isNotEmpty()) prefs.edit().remove("$key.cfi").remove("$key.progress").remove("$key.liveProgress").remove("$key.notes").remove("$key.marks").commit()
        }
    }
}
