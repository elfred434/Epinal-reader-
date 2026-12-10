package com.epinal.reader

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.epinal.core.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class BookRemovalDeviceTest {
    @Test
    fun removesNativeAndLegacyBooksWithoutTouchingFlutterPreferences() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val flutter = ctx.getSharedPreferences("FlutterSharedPreferences", Context.MODE_PRIVATE)
        val reader = ctx.getSharedPreferences("experimental-cfi-reader", Context.MODE_PRIVATE)
        val nativeRoot = File(ctx.filesDir, "native-library")
        val snapshots = File(ctx.filesDir, "legacy-snapshots")
        val target = File(ctx.filesDir, "legacy-import")
        val overlays = File(ctx.filesDir, "edition-overlays")
        val categories = File(ctx.filesDir, "category-overlay/categories.json")
        assertFalse(nativeRoot.exists()); assertFalse(snapshots.exists()); assertFalse(target.exists())
        assertTrue(flutter.edit().putString("flutter.marker", "kept").commit())
        val source = File(ctx.cacheDir, "remove-${UUID.randomUUID()}")
        try {
            // Native Kotlin book with reader state, overlay record and category assignment.
            val novel = Novel("native-roman", "Roman natif", "Auteur", "", 1)
            val epub = EpubBuilder.build(novel, CollectedNovel(listOf(Chapter("1", "Premier")), mapOf("1" to listOf("Texte"))))
            val book = NativeLibrary(nativeRoot).import(ByteArrayInputStream(epub))
            val prefix = "native.${book.id}."
            assertTrue(reader.edit().putString(prefix + "cfi", "epubcfi(/6/2)").putString(prefix + "notes", "[]").commit())
            CategoryStore(categories).create("Romans")
            CategoryStore(categories).classify("native:${book.id}", setOf("Romans"))
            BookRemoval.removeNative(ctx, book.id)
            assertTrue(NativeLibrary(nativeRoot).books().isEmpty())
            assertFalse(File(nativeRoot, "books/${book.id}.epub").exists())
            assertFalse(reader.all.keys.any { it.startsWith(prefix) })
            assertTrue(CategoryStore(categories).state().books.isEmpty())
            // Flutter book pending in the snapshot: copy removal is tombstoned, originals stay.
            val flutterSource = File(source, "books"); assertTrue(flutterSource.mkdirs())
            val legacyId = "legacy-remove-1"
            val legacyBook = org.json.JSONObject().put("id", legacyId).put("title", "Roman Flutter").put("author", "Auteur")
                .put("onlineSlug", "roman").put("onlinePending", true)
            val prefs = TypedPreferences.encode(mapOf("flutter.library.v2" to org.json.JSONArray().put(legacyBook).toString()))
            val snap = LegacySnapshot.create(flutterSource, prefs, snapshots)
            LegacyBookImporter.importCopies(snap, target)
            assertTrue(reader.edit().putString("$legacyId.cfi", "epubcfi(/6/4)").commit())
            BookRemoval.removeLegacy(ctx, legacyId)
            assertTrue(LegacyImportedIndex.read(snap, target).isEmpty())
            LegacySnapshot.verify(snap)
            assertFalse(reader.all.keys.any { it.startsWith("$legacyId.") })
            assertEquals("kept", flutter.getString("flutter.marker", null))
        } finally {
            flutter.edit().remove("flutter.marker").commit()
            val cleanup = reader.edit()
            reader.all.keys.filter { it.startsWith("native.") || it.startsWith("legacy-remove-1.") }.forEach { cleanup.remove(it) }
            cleanup.commit()
            nativeRoot.deleteRecursively(); snapshots.deleteRecursively(); target.deleteRecursively()
            overlays.deleteRecursively(); File(ctx.filesDir, "category-overlay").deleteRecursively()
            source.deleteRecursively()
        }
    }
}
