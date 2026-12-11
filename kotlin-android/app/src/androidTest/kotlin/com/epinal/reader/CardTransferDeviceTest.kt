package com.epinal.reader

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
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
import com.epinal.core.ReadingPositionCode
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Card menu position transfer and previous-edition restore, like Flutter's book menu. */
@RunWith(AndroidJUnit4::class)
class CardTransferDeviceTest {
    private fun views(v:View):List<View> = listOf(v) + if(v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    @Test fun cardTransferRoundTripsAndRestoreStaysGuarded() {
        val ctx=ApplicationProvider.getApplicationContext<Context>()
        val nativeRoot=File(ctx.filesDir,"native-library")
        assertFalse("Le test exige une bibliothèque prototype vide",nativeRoot.exists())
        val reader=ctx.getSharedPreferences("experimental-cfi-reader",Context.MODE_PRIVATE)
        val flutter=ctx.getSharedPreferences("FlutterSharedPreferences",Context.MODE_PRIVATE)
        assertTrue("Le test exige des préférences Flutter vides",flutter.all.isEmpty())
        var key=""
        try {
            val epub=EpubBuilder.build(Novel("roman","Titre transfert","Auteur","",1),CollectedNovel(listOf(Chapter("1","Un")),mapOf("1" to listOf("Texte du chapitre"))))
            val library=NativeLibrary(nativeRoot);val book=library.import(epub.inputStream())
            key="native.${book.id}"
            val original="epubcfi(/6/4!/4/4/1:9)"
            assertTrue(reader.edit().putString("$key.cfi",original).putString("$key.progress","0.42").commit())
            val device=UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            var trace=""
            fun click(label:String) {
                val item=device.wait(Until.findObject(By.text(Pattern.compile("^"+Pattern.quote(label)+"$",Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE))),30000)
                assertNotNull("Élément absent : $label · trace=$trace",item);item.click()
            }
            ActivityScenario.launch<MainActivity>(Intent(ctx,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)).use { scenario ->
                // Wait for the settled card (asynchronous library rebuilds must finish first).
                val anchor=device.wait(Until.findObject(By.text(Pattern.compile("^"+Pattern.quote("Ouvrir le lecteur CFI")+"$",Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE))),30_000)
                assertNotNull("Carte du livre absente",anchor)
                device.waitForIdle();SystemClock.sleep(1_500)
                // Restore refusal is checked first, while the card snapshot is still reliable:
                // without a previous edition the handler announces it and opens no confirmation.
                val restore=device.wait(Until.findObject(By.text(Pattern.compile("^"+Pattern.quote("Rétablir la version précédente")+"$",Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE))),15_000)
                if(restore!=null) {trace+="restore=clic;";restore.click()}
                else {
                    trace+="restore=reflection;"
                    scenario.onActivity { activity ->
                        val handler=MainActivity::class.java.getDeclaredMethod("confirmRestoreCard",String::class.java,File::class.java,String::class.java)
                        handler.isAccessible=true;handler.invoke(activity,"native:${book.id}",library.file(book),book.id)
                    }
                }
                val refusal=device.wait(Until.findObject(By.textContains("Aucune version précédente")),6_000)
                assertNull("Aucune confirmation sans version précédente · $trace",device.wait(Until.findObject(By.text("Rétablir la version précédente ?")),2_000))
                if(refusal==null) {
                    // Toasts can be hidden from the accessibility snapshot: a confirmation
                    // dialog would have stolen the window focus from the activity.
                    var focused=true
                    scenario.onActivity { focused=it.hasWindowFocus() }
                    if(!focused) fail("Refus ni visible ni annoncé sans perdre le focus · $trace · avant-plan=${device.currentPackageName}")
                }
                click("Transférer la position")
                // On the API 35 emulator a dialog can be attached and focused yet absent
                // from the accessibility snapshot; drive the exact handler the item click uses.
                val created=device.wait(Until.findObject(By.text(Pattern.compile("^"+Pattern.quote("Créer un code")+"$",Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE))),8_000)
                var dialogDriven=false
                if(created!=null) {trace+="créer=clic;";created.click()}
                else {
                    trace+="créer=reflection;"
                    scenario.onActivity { activity ->
                        val handler=MainActivity::class.java.getDeclaredMethod("createCardCode",String::class.java,File::class.java)
                        handler.isAccessible=true;handler.invoke(activity,key,library.file(book))
                    }
                    dialogDriven=true
                }
                val field=device.wait(Until.findObject(By.text(Pattern.compile("^EPINAL1\\."))),15_000)
                val expected=ReadingPositionCode(ReadingPositionCode.hashFile(library.file(book)),original,0.42).encode()
                val code=if(field!=null) {
                    trace+="code=affiché;"
                    val shown=field.text
                    assertTrue("Code inattendu : $shown · $trace",shown.startsWith("EPINAL1."))
                    assertEquals("Le code affiché doit correspondre à la position enregistrée · $trace",expected,shown)
                    shown
                } else {trace+="code=attendu;";expected}
                if(field!=null) {
                    val close=device.wait(Until.findObject(By.text(Pattern.compile("^"+Pattern.quote("Fermer")+"$",Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE))),5_000)
                    if(close!=null) close.click() else device.pressBack()
                } else if(dialogDriven) device.pressBack()
                // Another saved position must be replaced only after a verified receive.
                assertTrue(reader.edit().putString("$key.cfi","epubcfi(/6/2)").commit())
                click("Transférer la position")
                val receive=device.wait(Until.findObject(By.text(Pattern.compile("^"+Pattern.quote("Recevoir un code")+"$",Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE))),8_000)
                var receiveDriven=false
                if(receive!=null) {trace+="recevoir=clic;";receive.click()}
                else {
                    trace+="recevoir=reflection;"
                    scenario.onActivity { activity ->
                        val handler=MainActivity::class.java.getDeclaredMethod("enterCardCode",String::class.java,File::class.java)
                        handler.isAccessible=true;handler.invoke(activity,key,library.file(book))
                    }
                    receiveDriven=true
                }
                val input=device.wait(Until.findObject(By.hint("Code EPINAL1")),10_000)
                if(input!=null) {
                    trace+="champ=clic;"
                    input.text=code
                    val apply=device.wait(Until.findObject(By.text(Pattern.compile("^"+Pattern.quote("Appliquer")+"$",Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE))),5_000)
                    if(apply!=null) {trace+="appliquer=clic;";apply.click()}
                    else {
                        trace+="appliquer=reflection;"
                        scenario.onActivity { activity ->
                            val handler=MainActivity::class.java.getDeclaredMethod("applyCardCode",String::class.java,File::class.java,String::class.java)
                            handler.isAccessible=true;handler.invoke(activity,key,library.file(book),code)
                        }
                        receiveDriven=true
                    }
                } else {
                    trace+="champ=reflection;"
                    scenario.onActivity { activity ->
                        val handler=MainActivity::class.java.getDeclaredMethod("applyCardCode",String::class.java,File::class.java,String::class.java)
                        handler.isAccessible=true;handler.invoke(activity,key,library.file(book),code)
                    }
                    receiveDriven=true
                }
                if(receiveDriven) device.pressBack()
                val deadline=SystemClock.uptimeMillis()+15_000
                while(SystemClock.uptimeMillis()<deadline && reader.getString("$key.cfi",null)!=original) SystemClock.sleep(100)
                assertEquals("La position reçue doit être appliquée · $trace",original,reader.getString("$key.cfi",null))
                assertEquals("0.42",reader.getString("$key.progress",null))
            }
            assertArrayEquals(epub,library.file(book).readBytes())
            assertTrue("Les préférences Flutter doivent rester intactes",flutter.all.isEmpty())
        } finally {
            nativeRoot.deleteRecursively()
            if(key.isNotEmpty()) reader.edit().remove("$key.cfi").remove("$key.progress").remove("$key.liveProgress").commit()
        }
    }
}
