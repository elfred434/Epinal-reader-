package com.epinal.reader

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.epinal.core.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class AutomaticFlutterMigrationDeviceTest {
    @Test fun copiesRealFlutterLocationsAndCanResumeWithoutRewritingOriginal() {
        val ctx=ApplicationProvider.getApplicationContext<Context>()
        val src=File(ctx.applicationInfo.dataDir,"app_flutter");val snapshots=File(ctx.filesDir,"legacy-snapshots");val target=File(ctx.filesDir,"legacy-import")
        val prefs=ctx.getSharedPreferences("FlutterSharedPreferences",Context.MODE_PRIVATE)
        assertFalse(src.exists());assertFalse(snapshots.exists());assertFalse(target.exists());assertTrue(prefs.all.isEmpty())
        try {
            val books=File(src,"books");assertTrue(books.mkdirs())
            val epub=EpubBuilder.build(Novel("auto","Automatique","Auteur","",1),CollectedNovel(listOf(Chapter("1","Chapitre")),mapOf("1" to listOf("Texte conservé"))))
            val source=File(books,"auto-book.epub");source.writeBytes(epub)
            val index="""[{"id":"auto-book","title":"Automatique","cfi":"epubcfi(/6/2!/4/2:0)","progress":0.1}]"""
            assertTrue(prefs.edit().putString("flutter.library.v2",index).commit())
            val outcome=AutomaticFlutterMigration.run(ctx);assertNotNull(outcome);assertEquals(1,outcome!!.imported)
            assertNull(AutomaticFlutterMigration.run(ctx))
            val snapshot=File(snapshots,"flutter-snapshot-v1")
            assertEquals("imported",LegacyImportedIndex.read(snapshot,target).single().status)
            assertEquals(index,prefs.getString("flutter.library.v2",null));assertArrayEquals(epub,source.readBytes())
            assertTrue(File(target,"automatic-copy-v2.done").isFile)
        } finally {prefs.edit().clear().commit();src.deleteRecursively();snapshots.deleteRecursively();target.deleteRecursively()}
    }
    @Test fun incompleteImportIsNotMarkedCompleteAndIsRetryable() {
        val ctx=ApplicationProvider.getApplicationContext<Context>()
        val src=File(ctx.applicationInfo.dataDir,"app_flutter");val snapshots=File(ctx.filesDir,"legacy-snapshots");val target=File(ctx.filesDir,"legacy-import")
        val prefs=ctx.getSharedPreferences("FlutterSharedPreferences",Context.MODE_PRIVATE)
        assertFalse(src.exists());assertFalse(snapshots.exists());assertFalse(target.exists());assertTrue(prefs.all.isEmpty())
        try {
            val books=File(src,"books");assertTrue(books.mkdirs())
            val epub=EpubBuilder.build(Novel("auto","Automatique","Auteur","",1),CollectedNovel(listOf(Chapter("1","Chapitre")),mapOf("1" to listOf("Texte conservé"))))
            val source=File(books,"auto-book.epub");source.writeBytes(epub)
            val index="""[{"id":"auto-book","title":"Automatique"},{"id":"missing-book","title":"Absent"}]"""
            assertTrue(prefs.edit().putString("flutter.library.v2",index).commit())
            val first=AutomaticFlutterMigration.run(ctx)!!;assertEquals(1,first.imported);assertEquals(1,first.problems)
            assertFalse(File(target,"automatic-copy-v2.done").exists())
            val second=AutomaticFlutterMigration.run(ctx)!!;assertEquals(1,second.imported);assertEquals(1,second.problems)
            assertArrayEquals(epub,source.readBytes());assertEquals(index,prefs.getString("flutter.library.v2",null))
        } finally {prefs.edit().clear().commit();src.deleteRecursively();snapshots.deleteRecursively();target.deleteRecursively()}
    }

}
