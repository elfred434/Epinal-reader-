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
class OperationCancelDeviceTest {
    @Test fun cancelKeepsCacheAndOffersResume() {
        val ctx=ApplicationProvider.getApplicationContext<Context>();val jobs=File(ctx.filesDir,"native-operations");val caches=File(ctx.filesDir,"native-downloads")
        assertFalse(jobs.exists());assertFalse(caches.exists());assertFalse(NovelDownloadService.active.get())
        try {
            val store=NovelJobStore(jobs);store.create(Novel("roman","Roman","","",1))
            val chapter=Chapter("1","Un");val cache=DownloadCache(caches);cache.prepare("roman",listOf(chapter),false);cache.save("roman",chapter,listOf("Texte"))
            val device=UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            fun click(text:String) {val item=device.wait(Until.findObject(By.text(Pattern.compile("^"+Pattern.quote(text)+"$",Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE))),30000);assertNotNull("Élément absent : $text",item);item.click()}
            ActivityScenario.launch<OperationsActivity>(Intent(ctx,OperationsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)).use {
                click("Arrêter le téléchargement");click("Arrêter")
                val deadline=SystemClock.uptimeMillis()+10000
                while(SystemClock.uptimeMillis()<deadline && store.read()?.optString("state")!="cancelled") SystemClock.sleep(100)
                assertEquals("cancelled",store.read()!!.getString("state"));assertEquals(listOf("Texte"),cache.read("roman",chapter))
                assertNotNull(device.wait(Until.findObject(By.textContains("Reprendre le téléchargement")),30000))
            }
        } finally {jobs.deleteRecursively();caches.deleteRecursively()}
    }
}
