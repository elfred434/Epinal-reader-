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
import java.util.UUID
import java.util.regex.Pattern

@RunWith(AndroidJUnit4::class)
class CategoriesDeviceTest {
    @Test fun importedCategoryCanBeRenamedAndClassifiedWithoutTouchingFlutter() {
        val ctx=ApplicationProvider.getApplicationContext<Context>()
        val snapshots=File(ctx.filesDir,"legacy-snapshots");val target=File(ctx.filesDir,"legacy-import");val overlay=File(ctx.filesDir,"category-overlay")
        assertFalse(snapshots.exists());assertFalse(target.exists());assertFalse(overlay.exists())
        val source=File(ctx.cacheDir,"category-test-${UUID.randomUUID()}")
        val id="category-device"
        try {
            val books=File(source,"books");assertTrue(books.mkdirs())
            val epub=EpubBuilder.build(Novel("roman","Roman catégorie","Auteur","",1),CollectedNovel(listOf(Chapter("1","Un")),mapOf("1" to listOf("Chapitre un"))))
            val original=File(books,"$id.epub");original.writeBytes(epub)
            val index="""[{"id":"$id","title":"Roman catégorie","categories":["Romans"]}]"""
            val pref="VGhpcyBpcyB0aGUgcHJlZml4IGZvciBhIGxpc3Qu![\"Romans\",\"Vide\"]"
            val snapshot=LegacySnapshot.create(source,TypedPreferences.encode(mapOf("flutter.library.v2" to index,"flutter.categories.v1" to pref)),snapshots)
            val before=File(snapshot,"preferences.json").readBytes()
            assertEquals(1,LegacyBookImporter.importCopies(snapshot,target).imported)
            val device=UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            fun click(text:String) {val item=device.wait(Until.findObject(By.text(Pattern.compile("^"+Pattern.quote(text)+"$",Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE))),30000);assertNotNull("Texte introuvable : $text",item);item.click()}
            val intent=Intent(ctx,CategoriesActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ActivityScenario.launch<CategoriesActivity>(intent).use {
                click("Romans · 1 livre(s)");click("Renommer")
                val field=device.wait(Until.findObject(By.clazz("android.widget.EditText")),10000);assertNotNull(field)
                field.text="Fiction";click("Enregistrer")
                click("Fiction · 1 livre(s)");click("Afficher les livres")
                click("Roman catégorie\nFiction")
                click("Vide");click("Enregistrer")
                val store=CategoryStore(File(overlay,"categories.json"))
                val deadline=SystemClock.uptimeMillis()+10000
                while(SystemClock.uptimeMillis()<deadline && store.state().books["legacy:$id"]?.contains("Vide")!=true) SystemClock.sleep(100)
                val saved=store.state()
                assertTrue(saved.names.containsAll(listOf("Fiction","Vide")))
                assertEquals(setOf("Fiction","Vide"),saved.books["legacy:$id"]!!.toSet())
            }
            assertArrayEquals(before,File(snapshot,"preferences.json").readBytes())
            assertArrayEquals(epub,original.readBytes())
        } finally {source.deleteRecursively();snapshots.deleteRecursively();target.deleteRecursively();overlay.deleteRecursively()}
    }
}
