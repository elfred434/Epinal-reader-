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
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.regex.Pattern

@RunWith(AndroidJUnit4::class)
class AppearanceDeviceTest {
    private fun views(v:View):List<View> = listOf(v)+if(v is ViewGroup) (0 until v.childCount).flatMap {views(v.getChildAt(it))} else emptyList()
    @Test fun flutterAppearanceCanBeChangedWithoutWritingFlutterPreferences() {
        val ctx=ApplicationProvider.getApplicationContext<Context>()
        val old=ctx.getSharedPreferences("FlutterSharedPreferences",Context.MODE_PRIVATE)
        val prefs=ctx.getSharedPreferences("kotlin-reader-appearance",Context.MODE_PRIVATE)
        assertTrue(old.all.isEmpty());assertTrue(prefs.all.isEmpty())
        try {
            assertTrue(old.edit().putString("flutter.app.appearance","comfort").putInt("flutter.reader.theme",3).commit())
            assertEquals("comfort",Appearance.mode(ctx))
            val device=UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            fun click(text:String) {
                val item=device.wait(Until.findObject(By.text(Pattern.compile("^"+Pattern.quote(text)+"$",Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE))),30000)
                assertNotNull("Élément absent : $text",item);item.click()
            }
            ActivityScenario.launch<SettingsActivity>(Intent(ctx,SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)).use {scenario ->
                click("Apparence · Confort visuel");click("Sombre")
                val deadline=SystemClock.uptimeMillis()+30000;var found=false
                while(SystemClock.uptimeMillis()<deadline && !found) {
                    scenario.onActivity {a ->found=views(a.window.decorView).filterIsInstance<TextView>().any {it.text.toString()=="Apparence · Sombre"}}
                    if(!found) SystemClock.sleep(100)
                }
                assertTrue("Apparence non appliquée",found)
                assertEquals("dark",prefs.getString("appMode",null));assertEquals(2,prefs.getInt("theme",-1))
            }
            assertEquals("comfort",old.getString("flutter.app.appearance",null));assertEquals(3,old.getInt("flutter.reader.theme",-1))
        } finally {old.edit().clear().commit();prefs.edit().clear().commit()}
    }
}
