package com.epinal.reader

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.TextView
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

@RunWith(AndroidJUnit4::class)
class ReadingModeDeviceTest {
    private fun views(v:View):List<View> = listOf(v)+if(v is ViewGroup) (0 until v.childCount).flatMap {views(v.getChildAt(it))} else emptyList()
    @Test fun flutterModeIsRestoredAndChangingModeKeepsCurrentBookAndAnnotations() {
        val ctx=ApplicationProvider.getApplicationContext<Context>();val root=File(ctx.filesDir,"native-library")
        val reader=ctx.getSharedPreferences("experimental-cfi-reader",Context.MODE_PRIVATE)
        val appearance=ctx.getSharedPreferences("kotlin-reader-appearance",Context.MODE_PRIVATE)
        val flutter=ctx.getSharedPreferences("FlutterSharedPreferences",Context.MODE_PRIVATE)
        assertFalse(root.exists());assertTrue(appearance.all.isEmpty());assertTrue(flutter.all.isEmpty())
        var key=""
        try {
            assertTrue(flutter.edit().putString("flutter.reader.mode","rightToLeft").commit())
            val chapters=listOf(Chapter("1","Un"),Chapter("2","Deux"))
            val bytes=EpubBuilder.build(Novel("mode","Livre modes","Auteur","",2),CollectedNovel(chapters,mapOf("1" to listOf("Texte du premier chapitre"),"2" to listOf("Texte du second chapitre distinct"))))
            val lib=NativeLibrary(root);val book=lib.import(bytes.inputStream());key="native.${book.id}"
            val cfi="epubcfi(/6/4!/4/4/1:2)";val note="""[{"cfi":"epubcfi(/6/4!/4/4,/1:0,/1:6)","text":"Texte","note":"Note conservée"}]"""
            assertTrue(reader.edit().putString("$key.cfi",cfi).putString("$key.notes",note).commit())
            val device=UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            fun click(text:String) {
                val item=device.wait(Until.findObject(By.text(Pattern.compile("^"+Pattern.quote(text)+"$",Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE))),30000)
                assertNotNull("Texte introuvable : $text",item);item.click()
            }
            ActivityScenario.launch<CfiReaderActivity>(Intent(ctx,CfiReaderActivity::class.java).putExtra("bookId",book.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)).use {scenario ->
                fun awaitReady() {
                    val deadline=SystemClock.uptimeMillis()+90000;var screen=""
                    while(SystemClock.uptimeMillis()<deadline) {
                        scenario.onActivity {a->screen=views(a.window.decorView).filterIsInstance<TextView>().joinToString(" | "){it.text.toString()}}
                        if(screen.contains("expérimental · ouvert") && !reader.getString("$key.cfi","").isNullOrBlank()) return
                        if(screen.contains("Ouverture impossible")) break
                        SystemClock.sleep(250)
                    }
                    fail("Lecteur indisponible : $screen")
                }
                awaitReady();click("Options de lecture");click("Mode de lecture · De droite à gauche");click("Vertical, page par page")
                val deadline=SystemClock.uptimeMillis()+20000
                while(SystemClock.uptimeMillis()<deadline && appearance.getString("mode",null)!="vertical") SystemClock.sleep(100)
                assertEquals("vertical",appearance.getString("mode",null));awaitReady()
                val latch=CountDownLatch(1);var result=""
                scenario.onActivity {a->views(a.window.decorView).filterIsInstance<WebView>().single().evaluateJavascript("({text:Array.from(document.querySelectorAll('iframe')).map(x=>{try{return x.contentDocument.body.innerText}catch(e){return ''}}).join(' | '),highlights:document.querySelectorAll('[ref=hl]').length})") {v->result=v.orEmpty();latch.countDown()}}
                assertTrue(latch.await(20,TimeUnit.SECONDS));val report=org.json.JSONObject(result)
                assertTrue(report.getString("text").contains("second chapitre distinct"));assertTrue(report.getInt("highlights")>0)
                click("Options de lecture");click("Mode de lecture · Vertical, page par page");click("Défilement continu")
                val until=SystemClock.uptimeMillis()+20000
                while(SystemClock.uptimeMillis()<until && appearance.getString("mode",null)!="longStrip") SystemClock.sleep(100)
                assertEquals("longStrip",appearance.getString("mode",null));awaitReady()
            }
            assertEquals(note,reader.getString("$key.notes",null));assertEquals("rightToLeft",flutter.getString("flutter.reader.mode",null))
            assertArrayEquals(bytes,lib.file(book).readBytes())
        } finally {
            root.deleteRecursively();appearance.edit().clear().commit();flutter.edit().clear().commit()
            if(key.isNotEmpty()) reader.edit().remove("$key.cfi").remove("$key.notes").commit()
        }
    }
}
