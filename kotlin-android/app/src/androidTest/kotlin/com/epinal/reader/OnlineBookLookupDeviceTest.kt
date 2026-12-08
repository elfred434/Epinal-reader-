package com.epinal.reader

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.epinal.core.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class OnlineBookLookupDeviceTest {
    @Test fun matchesNativeNovelsAndRefusesAmbiguousFlutterLinks() {
        val ctx=ApplicationProvider.getApplicationContext<Context>();val native=File(ctx.filesDir,"native-library");val snapshots=File(ctx.filesDir,"legacy-snapshots");val target=File(ctx.filesDir,"legacy-import");val overlay=File(ctx.filesDir,"edition-overlays")
        assertFalse(native.exists());assertFalse(snapshots.exists());assertFalse(target.exists());assertFalse(overlay.exists())
        val source=File(ctx.cacheDir,"lookup-${UUID.randomUUID()}")
        try {
            val bytes=EpubBuilder.build(Novel("roman","Titre","Auteur","",1),CollectedNovel(listOf(Chapter("1","Un")),mapOf("1" to listOf("Texte"))))
            val library=NativeLibrary(native);val book=library.import(bytes.inputStream())
            val match=OnlineBookLookup.find(ctx,"roman")!!
            assertTrue(match.ready);assertEquals("native:${book.id}",match.identity);assertEquals(book.id,match.hash)
            assertNull(OnlineBookLookup.find(ctx,"autre"))
            val dir=File(source,"books");assertTrue(dir.mkdirs());File(dir,"old-book.epub").writeBytes(bytes)
            val index="""[{"id":"old-book","title":"Titre","onlineSlug":"roman"}]"""
            val snapshot=LegacySnapshot.create(source,TypedPreferences.encode(mapOf("flutter.library.v2" to index)),snapshots)
            assertEquals(1,LegacyBookImporter.importCopies(snapshot,target).imported)
            try {OnlineBookLookup.find(ctx,"roman");fail("Lien ambigu accepté")} catch(_:java.io.IOException) {}
            assertArrayEquals(bytes,library.file(book).readBytes());assertArrayEquals(bytes,File(dir,"old-book.epub").readBytes())
        } finally {native.deleteRecursively();snapshots.deleteRecursively();target.deleteRecursively();overlay.deleteRecursively();source.deleteRecursively()}
    }
}
