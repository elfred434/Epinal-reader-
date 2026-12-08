package com.epinal.reader

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.epinal.core.NovelProgressStore
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.regex.Pattern

@RunWith(AndroidJUnit4::class)
class NovelProgressDeviceTest {
    private fun views(v:View):List<View> = listOf(v)+if(v is ViewGroup) (0 until v.childCount).flatMap {views(v.getChildAt(it))} else emptyList()
    @Test fun savedFlutterNovelsCanBeClassifiedWithoutChangingFlutter() {
        val ctx=ApplicationProvider.getApplicationContext<Context>();val file=File(ctx.filesDir,"novel-progress")
        val prefs=ctx.getSharedPreferences("FlutterSharedPreferences",Context.MODE_PRIVATE)
        assertFalse(file.exists());assertTrue(prefs.all.isEmpty())
        try {
            val novels="""[{"slug":"roman-test","title":"Roman sauvegardé","author":"Auteur","chapterCount":2,"status":"ongoing"}]"""
            assertTrue(prefs.edit().putString("flutter.novelreader.saved.v1",novels).putString("flutter.novelreader.category.roman-test","favorite").commit())
            val device=UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            fun click(text:String) {
                val item=device.wait(Until.findObject(By.text(Pattern.compile("^"+Pattern.quote(text)+"$",Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE))),30000)
                assertNotNull("Élément absent : $text",item);item.click()
            }
            ActivityScenario.launch<CatalogActivity>(Intent(ctx,CatalogActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)).use {scenario ->
                click("Romans enregistrés")
                val deadline=SystemClock.uptimeMillis()+30000;var found=false
                while(SystemClock.uptimeMillis()<deadline && !found) {
                    scenario.onActivity {activity ->
                        val view=views(activity.window.decorView).filterIsInstance<TextView>().firstOrNull {it.text.toString()=="Catégorie · Favori"}
                        if(view!=null) {found=true;view.performClick()}
                    }
                    if(!found) SystemClock.sleep(100)
                }
                assertTrue("Roman enregistré absent",found);click("En lecture")
                val store=NovelProgressStore(File(file,"progress.json"));val end=SystemClock.uptimeMillis()+30000
                while(SystemClock.uptimeMillis()<end && store.state(prefs.all).categories["roman-test"]!="reading") SystemClock.sleep(100)
                assertEquals("reading",store.state(prefs.all).categories["roman-test"])
                assertEquals("Roman sauvegardé",store.state().saved.single().title)
            }
            assertEquals(novels,prefs.getString("flutter.novelreader.saved.v1",null));assertEquals("favorite",prefs.getString("flutter.novelreader.category.roman-test",null))
            assertTrue(File(file,"progress.json").readText().contains("ongoing"))
        } finally {file.deleteRecursively();prefs.edit().clear().commit()}
    }
}
