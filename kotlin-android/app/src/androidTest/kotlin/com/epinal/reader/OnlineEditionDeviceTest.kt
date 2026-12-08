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
class OnlineEditionDeviceTest {
    private fun book(text:String,extra:Boolean):ByteArray {
        val chapters=if(extra) listOf(Chapter("1","Un"),Chapter("2","Deux")) else listOf(Chapter("1","Un"))
        return EpubBuilder.build(Novel("roman","Titre","Auteur","",chapters.size),CollectedNovel(chapters,mapOf("1" to listOf(text))+(if(extra) mapOf("2" to listOf("Suite")) else emptyMap())))
    }
    @Test fun stagedUpdateRequiresReviewAndRetainsOriginalIdentity() {
        val ctx=ApplicationProvider.getApplicationContext<Context>();val root=File(ctx.filesDir,"native-library");val jobs=File(ctx.filesDir,"native-operations");val overlay=File(ctx.filesDir,"edition-overlays")
        assertFalse(root.exists());assertFalse(jobs.exists());assertFalse(overlay.exists())
        try {
            val original=book("Avant",false);val library=NativeLibrary(root);val entry=library.import(original.inputStream());val identity="native:${entry.id}"
            val job=NovelJobStore(jobs);job.create(Novel("roman","Titre","Auteur","",2),refresh=true,updateIdentity=identity)
            val token=job.startRun()!!.first;assertTrue(job.saveRun(token,book("Après",true)))
            val device=UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            fun click(text:String) {val item=device.wait(Until.findObject(By.text(Pattern.compile("^"+Pattern.quote(text)+"$",Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE))),30000);assertNotNull("Élément absent : $text",item);item.click()}
            ActivityScenario.launch<OperationsActivity>(Intent(ctx,OperationsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)).use {
                click("Examiner la mise à jour");click("Examiner");click("Nouvelle");click("Appliquer");click("OK")
                val until=SystemClock.uptimeMillis()+30000
                while(SystemClock.uptimeMillis()<until && job.read()!=null) SystemClock.sleep(100)
                assertNull(job.read());assertFalse(job.resultFile.exists())
                val active=EditionStore(overlay).current(identity,library.file(entry),entry.id)
                assertNotEquals(entry.id,active.hash);assertTrue(active.hasPrevious)
                assertTrue(EpubArchive(active.file).resource("OEBPS/chapter-1.xhtml").toString(Charsets.UTF_8).contains("Après"))
                assertArrayEquals(original,library.file(entry).readBytes())
            }
        } finally {root.deleteRecursively();jobs.deleteRecursively();overlay.deleteRecursively()}
    }
}
