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

/** The full « Outils de lecture » menu, mirroring Flutter's ReaderActionsSheet. */
@RunWith(AndroidJUnit4::class)
class ReaderActionsDeviceTest {
    private fun views(v:View):List<View> = listOf(v) + if(v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    @Test fun readerActionsMenuExposesEveryFlutterTool() {
        val ctx=ApplicationProvider.getApplicationContext<Context>()
        val root=File(ctx.filesDir,"native-library")
        assertFalse("Le test exige une bibliothèque prototype vide",root.exists())
        val pref=ctx.getSharedPreferences("experimental-cfi-reader",Context.MODE_PRIVATE)
        var key=""
        try {
            val bytes=EpubBuilder.build(Novel("roman","Titre","Auteur","",1),CollectedNovel(listOf(Chapter("1","Un")),mapOf("1" to listOf("Texte du premier chapitre"))))
            val library=NativeLibrary(root);val book=library.import(bytes.inputStream())
            key="native.${book.id}"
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
                // The reader must expose a position before a bookmark can be added.
                val cfiDeadline=SystemClock.uptimeMillis()+20_000
                while(SystemClock.uptimeMillis()<cfiDeadline && pref.getString("$key.cfi",null)==null) SystemClock.sleep(100)
                assertNotNull("Le lecteur n’a pas enregistré de position",pref.getString("$key.cfi",null))
                val device=UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
                fun find(label:String,timeout:Long)=device.wait(Until.findObject(By.text(Pattern.compile("^"+Pattern.quote(label)+"$",Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE))),timeout)
                fun click(label:String) { val item=find(label,30_000); assertNotNull("Élément absent : $label",item); item.click() }
                click("Outils")
                for(label in listOf("Rechercher dans le livre","Mes signets","Ajouter un signet","Passages et notes","Surligner la sélection","Mode de lecture","Confort de lecture")) {
                    assertNotNull("Outil absent du menu : $label",find(label,5_000))
                }
                // Without a selection the tool refuses politely and opens nothing.
                click("Surligner la sélection")
                assertNull("Aucun dialogue de note ne doit s’ouvrir sans sélection",device.wait(Until.findObject(By.clazz("android.widget.EditText")),2_000))
                // Add a bookmark from the menu, then see it in « Mes signets ».
                click("Outils");click("Ajouter un signet")
                val markDeadline=SystemClock.uptimeMillis()+15_000
                while(SystemClock.uptimeMillis()<markDeadline && !pref.getString("$key.marks",null).orEmpty().contains("Signet")) SystemClock.sleep(100)
                assertTrue("Le signet n’a pas été enregistré : ${pref.getString("$key.marks",null)}",pref.getString("$key.marks",null).orEmpty().contains("Signet"))
                click("Outils");click("Mes signets")
                assertNotNull("Le signet doit apparaître dans la liste",find("Kotlin · Signet",10_000))
                click("Fermer")
                // Reading tools: mode picker and reading comfort both open from the menu.
                click("Outils");click("Mode de lecture")
                assertNotNull("Le dialogue du mode de lecture doit s’ouvrir",find("Mode de lecture",5_000))
                click("Annuler")
                click("Outils");click("Confort de lecture")
                assertNotNull("Les options de lecture doivent s’ouvrir",find("Options de lecture",5_000))
                assertNotNull("La taille du texte doit être proposée",device.wait(Until.findObject(By.textContains("Taille du texte")),5_000))
                click("Fermer")
            }
            assertArrayEquals(bytes,library.file(book).readBytes())
        } finally {
            root.deleteRecursively()
            if(key.isNotEmpty()) pref.edit().remove("$key.cfi").remove("$key.marks").commit()
        }
    }
}
