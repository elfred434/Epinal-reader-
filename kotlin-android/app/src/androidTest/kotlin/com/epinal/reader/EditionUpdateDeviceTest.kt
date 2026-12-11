package com.epinal.reader

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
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
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

@RunWith(AndroidJUnit4::class)
class EditionUpdateDeviceTest {
    private fun views(v:View):List<View> = listOf(v)+if(v is ViewGroup) (0 until v.childCount).flatMap {views(v.getChildAt(it))} else emptyList()
    private fun epub(first:String,extra:Boolean):ByteArray {
        val chapters=if(extra) listOf(Chapter("1","Un"),Chapter("2","Deux")) else listOf(Chapter("1","Un"))
        return EpubBuilder.build(Novel("edition","Édition test","Auteur","",chapters.size),CollectedNovel(chapters,mapOf("1" to listOf(first))+(if(extra) mapOf("2" to listOf("Deuxième chapitre")) else emptyMap())))
    }
    @Test fun reviewedUpdateAndRestoreKeepBookIdentityAndOriginal() {
        val ctx=ApplicationProvider.getApplicationContext<Context>();val root=File(ctx.filesDir,"native-library");val overlay=File(ctx.filesDir,"edition-overlays")
        assertFalse(root.exists());assertFalse(overlay.exists())
        val input=File(ctx.cacheDir,"incoming-${UUID.randomUUID()}.epub")
        val prefs=ctx.getSharedPreferences("experimental-cfi-reader",Context.MODE_PRIVATE);var key=""
        try {
            val original=epub("Texte original",false);input.writeBytes(epub("Texte corrigé",true))
            val lib=NativeLibrary(root);val book=lib.import(original.inputStream());key="native.${book.id}"
            val initial="epubcfi(/6/2!/4/4/1:1)"
            assertTrue(prefs.edit().putString("$key.cfi",initial).putString("$key.progress","0.25").commit())
            val device=UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            fun click(label:String) {
                val item=device.wait(Until.findObject(By.text(Pattern.compile("^"+Pattern.quote(label)+"$",Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE))),30000)
                assertNotNull("Élément absent : $label",item);item.click()
            }
            val intent=Intent(ctx,EditionUpdateActivity::class.java).putExtra("bookId",book.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ActivityScenario.launch<EditionUpdateActivity>(intent).use {scenario ->
                assertNotNull(device.wait(Until.findObject(By.textContains("Livre : Édition test")),30000))
                scenario.onActivity { activity ->
                    val callback=EditionUpdateActivity::class.java.getDeclaredMethod("onActivityResult",Int::class.javaPrimitiveType,Int::class.javaPrimitiveType,Intent::class.java)
                    callback.isAccessible=true
                    callback.invoke(activity,7934,Activity.RESULT_OK,Intent().setData(Uri.fromFile(input)))
                }
                click("Examiner");click("Nouvelle");click("Appliquer");click("OK")
                val store=EditionStore(overlay);val deadline=SystemClock.uptimeMillis()+15000
                while(SystemClock.uptimeMillis()<deadline && store.current("native:${book.id}",lib.file(book),book.id).hash==book.id) SystemClock.sleep(100)
                val active=store.current("native:${book.id}",lib.file(book),book.id)
                assertNotEquals(book.id,active.hash);assertTrue(active.hasPrevious)
                assertTrue(EpubArchive(active.file).resource("OEBPS/chapter-1.xhtml").toString(Charsets.UTF_8).contains("Texte corrigé"))
                assertArrayEquals(original,lib.file(book).readBytes())
            }
            // The regular reader must use the selected edition rather than the immutable base.
            ActivityScenario.launch<CfiReaderActivity>(Intent(ctx,CfiReaderActivity::class.java).putExtra("bookId",book.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)).use {scenario ->
                assertNotNull(device.wait(Until.findObject(By.textContains("expérimental · ouvert")),90000))
                val latch=CountDownLatch(1);var text=""
                scenario.onActivity {a->views(a.window.decorView).filterIsInstance<WebView>().single().evaluateJavascript("Array.from(document.querySelectorAll('iframe')).map(x=>{try{return x.contentDocument.body.innerText}catch(e){return ''}}).join(' | ')") {value->text=value.orEmpty();latch.countDown()}}
                assertTrue(latch.await(20,TimeUnit.SECONDS));assertTrue("Le lecteur doit ouvrir la nouvelle édition : $text",text.contains("Texte corrigé"))
            }
            ActivityScenario.launch<EditionUpdateActivity>(intent).use {
                assertNotNull(device.wait(Until.findObject(By.textContains("Livre : Édition test")),30000))
                click("Restaurer l’édition précédente");click("Restaurer");click("OK")
                val store=EditionStore(overlay);val deadline=SystemClock.uptimeMillis()+15000
                while(SystemClock.uptimeMillis()<deadline && store.current("native:${book.id}",lib.file(book),book.id).hash!=book.id) SystemClock.sleep(100)
                val restored=store.current("native:${book.id}",lib.file(book),book.id)
                assertEquals(book.id,restored.hash);assertEquals(EditionResume(initial,0.25),restored.pendingResume)
            }
            ActivityScenario.launch<CfiReaderActivity>(Intent(ctx,CfiReaderActivity::class.java).putExtra("bookId",book.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)).use {
                assertNotNull(device.wait(Until.findObject(By.textContains("expérimental · ouvert")),90000))
                assertNull(EditionStore(overlay).current("native:${book.id}",lib.file(book),book.id).pendingResume)
                assertEquals("0.25",prefs.getString("$key.progress",null))
            }
            assertArrayEquals(original,lib.file(book).readBytes())
        } finally {
            root.deleteRecursively();overlay.deleteRecursively();input.delete()
            if(key.isNotEmpty()) prefs.edit().remove("$key.cfi").remove("$key.progress").remove("$key.notes").remove("$key.marks").commit()
        }
    }
    @Test fun flutterCopyKeepsLegacyIdentityWhenEditionChanges() {
        val ctx=ApplicationProvider.getApplicationContext<Context>()
        val snapshots=File(ctx.filesDir,"legacy-snapshots");val target=File(ctx.filesDir,"legacy-import");val overlay=File(ctx.filesDir,"edition-overlays")
        assertFalse(snapshots.exists());assertFalse(target.exists());assertFalse(overlay.exists())
        val source=File(ctx.cacheDir,"legacy-edition-${UUID.randomUUID()}");val incoming=File(ctx.cacheDir,"legacy-new-${UUID.randomUUID()}.epub")
        val prefs=ctx.getSharedPreferences("experimental-cfi-reader",Context.MODE_PRIVATE);val id="edition-legacy"
        try {
            val books=File(source,"books");assertTrue(books.mkdirs())
            val bytes=epub("Ancienne version Flutter",false);File(books,"$id.epub").writeBytes(bytes);incoming.writeBytes(epub("Version corrigée Flutter",true))
            val cfi="epubcfi(/6/2!/4/4/1:1)"
            val index="""[{"id":"$id","title":"Titre Flutter","cfi":"$cfi","progress":0.25}]"""
            val notes="""[{"cfi":"epubcfi(/6/2!/4/4,/1:0,/1:3)","text":"Anc","note":"Note Flutter"}]"""
            val snapshot=LegacySnapshot.create(source,TypedPreferences.encode(mapOf("flutter.library.v2" to index,"flutter.highlights.$id" to notes)),snapshots)
            assertEquals(1,LegacyBookImporter.importCopies(snapshot,target).imported)
            val before=File(snapshot,"preferences.json").readBytes()
            val entry=LegacyImportedIndex.read(snapshot,target).single();val hash=entry.nativeId!!
            val base=NativeLibrary(File(target,"native-library")).file(NativeLibrary(File(target,"native-library")).books().single())
            val store=EditionStore(overlay);val review=EditionUpdates.compare(base,incoming)
            store.apply("legacy:$id",base,hash,incoming,review,review.conflicts.associate {it.path to false},EditionResume(cfi,0.25))
            assertEquals(hash,LegacyImportedIndex.read(snapshot,target).single().nativeId)
            val device=UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            ActivityScenario.launch<CfiReaderActivity>(Intent(ctx,CfiReaderActivity::class.java).putExtra("legacyId",id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)).use {scenario ->
                assertNotNull(device.wait(Until.findObject(By.textContains("expérimental · ouvert")),90000))
                val latch=CountDownLatch(1);var text=""
                scenario.onActivity {a->views(a.window.decorView).filterIsInstance<WebView>().single().evaluateJavascript("Array.from(document.querySelectorAll('iframe')).map(x=>{try{return x.contentDocument.body.innerText}catch(e){return ''}}).join(' | ')") {value->text=value.orEmpty();latch.countDown()}}
                assertTrue(latch.await(20,TimeUnit.SECONDS));assertTrue("Édition Flutter mise à jour absente : $text",text.contains("Version corrigée Flutter"))
            }
            assertArrayEquals(before,File(snapshot,"preferences.json").readBytes());assertArrayEquals(bytes,File(books,"$id.epub").readBytes())
            assertEquals(notes,LegacyImportedIndex.read(snapshot,target).single().highlights)
        } finally {
            source.deleteRecursively();incoming.delete();snapshots.deleteRecursively();target.deleteRecursively();overlay.deleteRecursively()
            prefs.edit().remove("$id.cfi").remove("$id.progress").remove("$id.notes").remove("$id.marks").commit()
        }
    }
    @Test fun stagedOperationReviewAppliesUpdateAndFinalisesJob() {
        val ctx=ApplicationProvider.getApplicationContext<Context>()
        val root=File(ctx.filesDir,"native-library");val overlay=File(ctx.filesDir,"edition-overlays");val jobsRoot=File(ctx.filesDir,"native-operations")
        assertFalse(root.exists());assertFalse(overlay.exists());assertFalse(jobsRoot.exists())
        val prefs=ctx.getSharedPreferences("experimental-cfi-reader",Context.MODE_PRIVATE);var key=""
        try {
            val original=epub("Texte original",false);val incoming=epub("Texte corrigé",true)
            val lib=NativeLibrary(root);val book=lib.import(original.inputStream());key="native.${book.id}"
            val initial="epubcfi(/6/2!/4/4/1:1)"
            assertTrue(prefs.edit().putString("$key.cfi",initial).putString("$key.progress","0.25").commit())
            // Stage a ready refresh operation carrying this book's update identity.
            val jobs=NovelJobStore(jobsRoot)
            jobs.create(Novel("edition","Édition test","Auteur","",1),refresh=true,updateIdentity="native:${book.id}")
            val run=jobs.startRun()!!
            assertTrue(jobs.saveRun(run.first,incoming))
            assertEquals("ready",jobs.read()!!.getString("state"))
            val device=UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            fun click(label:String) {
                val item=device.wait(Until.findObject(By.text(Pattern.compile("^"+Pattern.quote(label)+"$",Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE))),30000)
                assertNotNull("Élément absent : $label",item);item.click()
            }
            val intent=Intent(ctx,EditionUpdateActivity::class.java).putExtra("bookId",book.id).putExtra("reviewOperation",true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ActivityScenario.launch<EditionUpdateActivity>(intent).use {
                // The staged operation starts the comparison automatically.
                click("Examiner");click("Nouvelle");click("Appliquer");click("OK")
                val store=EditionStore(overlay);val deadline=SystemClock.uptimeMillis()+15000
                while(SystemClock.uptimeMillis()<deadline && store.current("native:${book.id}",lib.file(book),book.id).hash==book.id) SystemClock.sleep(100)
                val active=store.current("native:${book.id}",lib.file(book),book.id)
                assertNotEquals(book.id,active.hash);assertTrue(active.hasPrevious)
                assertTrue(EpubArchive(active.file).resource("OEBPS/chapter-1.xhtml").toString(Charsets.UTF_8).contains("Texte corrigé"))
                // Applying finalises the operation: no job or staged result remains.
                assertNull(jobs.read());assertFalse(jobs.resultFile.exists())
                assertEquals(initial,prefs.getString("$key.cfi",null))
                assertEquals("0.25",prefs.getString("$key.progress",null))
            }
            assertArrayEquals(original,lib.file(book).readBytes())
        } finally {
            root.deleteRecursively();overlay.deleteRecursively();jobsRoot.deleteRecursively()
            if(key.isNotEmpty()) prefs.edit().remove("$key.cfi").remove("$key.progress").remove("$key.notes").remove("$key.marks").commit()
        }
    }

}
