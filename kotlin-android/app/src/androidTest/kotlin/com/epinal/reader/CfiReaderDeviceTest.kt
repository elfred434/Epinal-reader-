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
import com.epinal.core.LegacyBookImporter
import com.epinal.core.LegacySnapshot
import com.epinal.core.Novel
import com.epinal.core.TypedPreferences
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class CfiReaderDeviceTest {
    private fun views(v:View):List<View> = listOf(v) + if(v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    @Test fun legacyCfiOpensTheSecondChapterWithoutModifyingOriginal() {
        val ctx=ApplicationProvider.getApplicationContext<Context>()
        val snapshots=File(ctx.filesDir,"legacy-snapshots")
        val target=File(ctx.filesDir,"legacy-import")
        // Never erase a developer's existing prototype data.
        assertFalse("Le test exige un prototype sans données de migration existantes",snapshots.exists())
        assertFalse("Le test exige un prototype sans données de migration existantes",target.exists())
        val source=File(ctx.cacheDir,"test-fixture-${UUID.randomUUID()}")
        val id="device-${UUID.randomUUID()}"
        val pref=ctx.getSharedPreferences("experimental-cfi-reader",Context.MODE_PRIVATE)
        try {
            val books=File(source,"books");assertTrue(books.mkdirs())
            val chapters=listOf(Chapter("1","Premier"),Chapter("2","Deuxième"))
            val originalBytes=EpubBuilder.build(Novel("roman","Roman test","Auteur","",2),CollectedNovel(chapters,mapOf("1" to listOf("Texte du premier chapitre"),"2" to listOf("Le second chapitre particulier"))))
            // A deliberately scripted EPUB must not be able to execute its own code.
            val rewritten=java.io.ByteArrayOutputStream()
            var injectionCount=0
            java.util.zip.ZipInputStream(originalBytes.inputStream()).use { input ->
                java.util.zip.ZipOutputStream(rewritten).use { output ->
                    while(true) {
                        val e=input.nextEntry ?: break
                        output.putNextEntry(java.util.zip.ZipEntry(e.name))
                        if(e.name == "OEBPS/chapter-2.xhtml") {
                            val html=input.readBytes().toString(Charsets.UTF_8)
                            assertTrue("Le chapitre ciblé ne comporte pas de balise body",html.contains("</body>"))
                            val injected=html.replace("</body>","<script>window.top.__epinalAttack = true;</script></body>")
                            assertTrue(injected.contains("window.top.__epinalAttack"));injectionCount++
                            output.write(injected.toByteArray(Charsets.UTF_8))
                        } else input.copyTo(output)
                        output.closeEntry();input.closeEntry()
                    }
                }
            }
            assertEquals("Le scénario malveillant doit avoir modifié un chapitre",1,injectionCount)
            val bytes=rewritten.toByteArray()
            val original=File(books,"$id.epub");original.writeBytes(bytes)
            val initial="epubcfi(/6/4!/4/4/1:2)"
            val index="""[{"id":"$id","title":"Roman test","cfi":"$initial","progress":0.5}]"""
            val highlight="epubcfi(/6/4!/4/4,/1:0,/1:6)"
            val highlights=org.json.JSONArray().put(org.json.JSONObject().put("cfi",highlight).put("text","Le sec").put("note","Une note originale")).toString()
            val saved=TypedPreferences.encode(mapOf("flutter.library.v2" to index,"flutter.highlights.$id" to highlights))
            val snapshot=LegacySnapshot.create(source,saved,snapshots)
            val result=LegacyBookImporter.importCopies(snapshot,target)
            val record=File(target,"records/$id.json").readText()
            assertEquals("La copie EPUB n’est pas importable : $record",1,result.imported)
            val intent=Intent(ctx,CfiReaderActivity::class.java).putExtra("legacyId",id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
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
                assertTrue("Le lecteur CFI ne s’est pas ouvert : $screen",ready)
                val latch=CountDownLatch(1);var result=""
                scenario.onActivity { activity ->
                    val web=views(activity.window.decorView).filterIsInstance<WebView>().single()
                    web.evaluateJavascript("({text:Array.from(document.querySelectorAll('iframe')).map(x=>{try{return x.contentDocument.body.innerText}catch(e){return ''}}).join(' | '), highlights:document.querySelectorAll('[ref=hl]').length, attack:!!window.__epinalAttack})") { value -> result=value ?: "";latch.countDown() }
                }
                assertTrue("WebView sans réponse",latch.await(20,TimeUnit.SECONDS))
                val report=org.json.JSONObject(result)
                assertTrue("Le deuxième chapitre n’est pas affiché : $result",report.getString("text").contains("second chapitre particulier",ignoreCase=true))
                assertTrue("Le surlignage d’origine n’a pas été restauré : $result",report.getInt("highlights")>0)
                assertFalse("Un script contenu dans le livre a pu s’exécuter",report.getBoolean("attack"))
                val device=UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
                fun click(label:String) {
                    val item=device.wait(Until.findObject(By.text(Pattern.compile("^"+Pattern.quote(label)+"$",Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE))),30000)
                    assertNotNull("Élément absent : $label",item);item.click()
                }
                click("Notes");click("Flutter · Le sec · Une note originale");click("Modifier la note")
                val field=device.wait(Until.findObject(By.clazz("android.widget.EditText")),10000);assertNotNull(field);field.text="Note modifiée"
                click("Enregistrer")
                val deadline2=SystemClock.uptimeMillis()+15000
                while(SystemClock.uptimeMillis()<deadline2 && !pref.getString("$id.notes","").orEmpty().contains("Note modifiée")) SystemClock.sleep(100)
                assertTrue(pref.getString("$id.notes","").orEmpty().contains("Note modifiée"))
                assertEquals("[0]",pref.getString("$id.hiddenHighlights",null))
                click("Notes");click("Kotlin · Le sec · Note modifiée");click("Supprimer");click("Supprimer")
                val deadline3=SystemClock.uptimeMillis()+15000
                while(SystemClock.uptimeMillis()<deadline3 && pref.getString("$id.notes",null)!="[]") SystemClock.sleep(100)
                assertEquals("[]",pref.getString("$id.notes",null))
            }
            assertArrayEquals(bytes,original.readBytes())
            assertEquals(initial,(com.epinal.core.TypedPreferences.decode(snapshot.resolve("preferences.json").readText())["flutter.library.v2"] as String).let { org.json.JSONArray(it).getJSONObject(0).getString("cfi") })
            assertTrue("La nouvelle position n’a pas été enregistrée",pref.getString("$id.cfi","")!!.startsWith("epubcfi("))
        } finally {
            source.deleteRecursively();snapshots.deleteRecursively();target.deleteRecursively()
            pref.edit().remove("$id.cfi").remove("$id.notes").remove("$id.marks").remove("$id.hiddenHighlights").remove("$id.hiddenMarks").commit()
        }
    }
    @Test fun androidRejectsUtf16ExternalEntityDeclarations() {
        val ctx=ApplicationProvider.getApplicationContext<Context>()
        val file=File(ctx.cacheDir,"test-unsafe-${UUID.randomUUID()}.epub")
        try {
            val xml="""<?xml version="1.0"?><!DOCTYPE x [<!ENTITY e SYSTEM "file:///etc/passwd">]><container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="&e;"/></rootfiles></container>"""
            val payload=byteArrayOf(0xff.toByte(),0xfe.toByte())+xml.toByteArray(Charsets.UTF_16LE)
            java.util.zip.ZipOutputStream(file.outputStream()).use { zip ->
                zip.putNextEntry(java.util.zip.ZipEntry("mimetype"));zip.write("application/epub+zip".toByteArray());zip.closeEntry()
                zip.putNextEntry(java.util.zip.ZipEntry("META-INF/container.xml"));zip.write(payload);zip.closeEntry()
            }
            try { com.epinal.core.EpubArchive(file).metadata(); fail("Une déclaration externe doit être rejetée") }
            catch (expected:com.epinal.core.EpubException) { assertTrue(expected.message.orEmpty().isNotBlank()) }
        } finally { file.delete() }
    }
}
