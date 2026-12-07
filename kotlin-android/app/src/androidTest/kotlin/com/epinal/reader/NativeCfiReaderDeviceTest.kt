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
        var key=""
        try {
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
                    views(activity.window.decorView).filterIsInstance<WebView>().single().evaluateJavascript("({text:Array.from(document.querySelectorAll('iframe')).map(x=>{try{return x.contentDocument.body.innerText}catch(e){return ''}}).join(' | '), highlights:document.querySelectorAll('[ref=hl]').length})") { value -> result=value ?: "";latch.countDown() }
                }
                assertTrue(latch.await(20,TimeUnit.SECONDS))
                val report=org.json.JSONObject(result)
                assertTrue(report.getString("text").contains("second chapitre particulier",ignoreCase=true))
                assertTrue(report.getInt("highlights")>0)
            }
            assertArrayEquals(bytes,library.file(book).readBytes())
            assertEquals(note,pref.getString("$key.notes",null))
            assertTrue(pref.getString("$key.cfi","")!!.startsWith("epubcfi("))
        } finally {
            root.deleteRecursively()
            if(key.isNotEmpty()) pref.edit().remove("$key.cfi").remove("$key.notes").remove("$key.marks").commit()
        }
    }
}
