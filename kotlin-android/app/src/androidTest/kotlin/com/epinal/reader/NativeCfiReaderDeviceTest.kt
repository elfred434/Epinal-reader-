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
import java.util.regex.Pattern
import com.epinal.core.Chapter
import com.epinal.core.CollectedNovel
import com.epinal.core.EpubBuilder
import com.epinal.core.NativeLibrary
import com.epinal.core.Novel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class NativeCfiReaderDeviceTest {
    private fun views(v:View):List<View> = listOf(v) + if(v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    @Test fun nativeBookRestoresCfiAndNotesWithoutChangingEpub() {
        val ctx=ApplicationProvider.getApplicationContext<Context>()
        val root=File(ctx.filesDir,"native-library")
        assertFalse("Le test exige une bibliothèque prototype vide",root.exists())
        val pref=ctx.getSharedPreferences("experimental-cfi-reader",Context.MODE_PRIVATE)
        val appearance=ctx.getSharedPreferences("kotlin-reader-appearance",Context.MODE_PRIVATE)
        assertTrue("Le test exige des options de lecture vides",appearance.all.isEmpty())
        var key=""
        try {
            assertTrue(appearance.edit().putInt("font",24).putInt("theme",2).commit())
            val chapters=listOf(Chapter("1","Un"),Chapter("2","Deux"))
            val bytes=EpubBuilder.build(Novel("roman","Titre","Auteur","",2),CollectedNovel(chapters,mapOf("1" to listOf("Texte du premier chapitre"),"2" to listOf("Le second chapitre particulier"))))
            val library=NativeLibrary(root);val book=library.import(bytes.inputStream())
            key="native.${book.id}"
            val cfi="epubcfi(/6/4!/4/4/1:2)"
            val note="""[{"cfi":"epubcfi(/6/4!/4/4,/1:0,/1:6)","text":"Le sec","note":"Ma note"}]"""
            assertTrue(pref.edit().putString("$key.cfi",cfi).putString("$key.notes",note).commit())
            val intent=Intent(ctx,CfiReaderActivity::class.java).putExtra("bookId",book.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ActivityScenario.launch<CfiReaderActivity>(intent).use { scenario ->
                val deadline=SystemClock.uptimeMillis()+90_000
                var ready=false;var screen=""
                while(SystemClock.uptimeMillis()<deadline && !ready && !screen.contains("Ouverture impossible")) {
                    scenario.onActivity { activity ->
                        screen=views(activity.window.decorView).filterIsInstance<TextView>().joinToString(" | ") { it.text.toString() }
                        ready=screen.contains("expérimental · ouvert")
                    }
                    if(!ready) SystemClock.sleep(250)
                }
                assertTrue("Lecteur non ouvert : $screen",ready)
                val latch=CountDownLatch(1);var result=""
                scenario.onActivity { activity ->
                    views(activity.window.decorView).filterIsInstance<WebView>().single().evaluateJavascript("({text:Array.from(document.querySelectorAll('iframe')).map(x=>{try{return x.contentDocument.body.innerText}catch(e){return ''}}).join(' | '), highlights:document.querySelectorAll('[ref=hl]').length, background:document.getElementById('viewer').style.backgroundColor})") { value -> result=value ?: "";latch.countDown() }
                }
                assertTrue(latch.await(20,TimeUnit.SECONDS))
                val report=org.json.JSONObject(result)
                assertTrue(report.getString("text").contains("second chapitre particulier",ignoreCase=true))
                assertTrue(report.getInt("highlights")>0)
                assertEquals("rgb(23, 23, 23)",report.getString("background"))
                val device=UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
                fun click(label:String) {
                    val item=device.wait(Until.findObject(By.text(Pattern.compile("^"+Pattern.quote(label)+"$",Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE))),30000)
                    assertNotNull("Élément absent : $label",item);item.click()
                }
                click("Options de lecture");click("Taille du texte · 24");click("20")
                val end=SystemClock.uptimeMillis()+10000
                while(SystemClock.uptimeMillis()<end && appearance.getInt("font",0)!=20) SystemClock.sleep(100)
                assertEquals(20,appearance.getInt("font",0))
                click("Rechercher")
                val input=device.wait(Until.findObject(By.clazz("android.widget.EditText")),10000);assertNotNull(input)
                input.text="second chapitre";click("Rechercher")
                assertNotNull("Le résultat de recherche doit apparaître",device.wait(Until.findObject(By.textContains("résultat(s)")),60000))
                val hit=device.wait(Until.findObject(By.textContains("second chapitre particulier")),30000)
                assertNotNull("La recherche doit trouver le chapitre",hit)
                hit.click()
            }
            assertArrayEquals(bytes,library.file(book).readBytes())
            assertEquals(note,pref.getString("$key.notes",null))
            assertTrue(pref.getString("$key.cfi","")!!.startsWith("epubcfi("))
        } finally {
            root.deleteRecursively()
            appearance.edit().clear().commit()
            if(key.isNotEmpty()) pref.edit().remove("$key.cfi").remove("$key.notes").remove("$key.marks").commit()
        }
    }
}
