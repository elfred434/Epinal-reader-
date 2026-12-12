package com.epinal.reader

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.epinal.core.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Migration on a representative copy of a real Flutter library: several books,
 * covers, annotations, categories, novel-reader state, reader settings and an
 * online book still waiting for its chapters — including unknown index fields.
 * Proves full fidelity (originals and preferences untouched), correct import
 * statuses and repeatability without duplicates.
 */
@RunWith(AndroidJUnit4::class)
class RepresentativeMigrationDeviceTest {
    @Test
    fun representativeLibraryMigratesCompletelyAndIsRepeatable() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val src = File(ctx.applicationInfo.dataDir, "app_flutter")
        val snapshots = File(ctx.filesDir, "legacy-snapshots")
        val target = File(ctx.filesDir, "legacy-import")
        val prefs = ctx.getSharedPreferences("FlutterSharedPreferences", Context.MODE_PRIVATE)
        assertFalse(src.exists()); assertFalse(snapshots.exists()); assertFalse(target.exists()); assertTrue(prefs.all.isEmpty())
        try {
            val books = File(src, "books"); assertTrue(books.mkdirs())
            val covers = File(src, "covers"); assertTrue(covers.mkdirs())
            fun epubFor(id: String, title: String, text: String) = EpubBuilder.build(
                Novel(id, title, "Auteur Réel", "", 1),
                CollectedNovel(listOf(Chapter("1", "Chapitre unique")), mapOf("1" to listOf(text)))
            )
            val first = epubFor("book-one", "Le Premier Livre", "Texte du premier roman, matière abondante pour la lecture.")
            File(books, "book-one.epub").writeBytes(first)
            val second = epubFor("book-two", "Le Second Livre", "Texte du second roman.")
            File(books, "book-two.epub").writeBytes(second)
            File(covers, "book-one.jpg").writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3))

            val index = """[
                {"id":"book-one","title":"Le Premier Livre","author":"Auteur Réel","cover":true,"cfi":"epubcfi(/6/4!/4/4/1:2)","progress":0.42,"categories":["classique"],"champInconnu":"à-conserver","updatedAt":1710000000000},
                {"id":"book-two","title":"Le Second Livre","author":"Autrice","cover":false,"cfi":null,"progress":0.0,"categories":[]},
                {"id":"book-pending","title":"Roman En Attente","author":"Anonyme","cover":false,"cfi":null,"progress":0.0,"categories":[],"onlineSlug":"mon-roman","onlinePending":true}
            ]"""
            val editor = prefs.edit().putString("flutter.library.v2", index)
            // Annotations et sauvegardes d'édition par livre (familles conservées à l'identique).
            LegacyLibrary.parse(index).forEach { book ->
                editor
                    .putString("flutter.marks.${book.id}", """[{"cfi":"epubcfi(/6/4!/4/4/1:2)","text":"passage noté ${book.id}"}]""")
                    .putString("flutter.highlights.${book.id}", """[{"cfi":"epubcfi(/6/4!/4/4/1:4)","text":"surligné ${book.id}"}]""")
                    .putString("flutter.locations.${book.id}", """[{"cfi":"epubcfi(/6/4!/4/4/2:0)","progress":0.42}]""")
                    .putString("flutter.edition.backup.${book.id}", """{"cfi":"epubcfi(/6/4!/4/4/1:2)","progress":0.42}""")
            }
            editor
                .putString("flutter.categories.v1", """{"classique":"Classique","fantasy":"Fantasy"}""")
                .putString("flutter.novelreader.book.mon-roman", """{"slug":"mon-roman","title":"Mon Roman En Ligne","author":"Plume","description":"Description","chapterCount":12,"coverImageUrl":""}""")
                .putString("flutter.novelreader.read.mon-roman", """["1","2"]""")
                .putString("flutter.novelreader.category.mon-roman", "classique")
                .putString("flutter.novelreader.saved.v1", """[{"slug":"mon-roman","title":"Mon Roman En Ligne","author":"Plume"}]""")
                .putString("flutter.novelreader.history.v1", """[{"slug":"mon-roman","title":"Mon Roman En Ligne","author":"Plume","chapter":"2","number":2,"readAt":1710000000000}]""")
                .putInt("flutter.reader.font", 20)
                .putInt("flutter.reader.theme", 1)
                .putString("flutter.reader.mode", "rightToLeft")
            assertTrue(editor.commit())

            val preferencesBefore = prefs.all.mapValues { it.value.toString() }
            val originals = src.walkTopDown().filter { it.isFile }.associate { it.relativeTo(src).path to it.readBytes() }
            assertTrue(originals.size >= 3)

            val outcome = AutomaticFlutterMigration.run(ctx)
            assertNotNull(outcome)
            assertEquals(2, outcome!!.imported)
            assertEquals(1, outcome.pending)
            assertEquals(0, outcome.problems)

            // Originals byte-identical and preferences untouched.
            originals.forEach { (path, bytes) ->
                assertArrayEquals("Original modifié : $path", bytes, File(src, path).readBytes())
            }
            assertEquals(preferencesBefore, prefs.all.mapValues { it.value.toString() })

            // Snapshot verified; every legacy identity carries the right status.
            val snapshot = File(snapshots, "flutter-snapshot-v1")
            LegacySnapshot.verify(snapshot)
            val imported = LegacyImportedIndex.read(snapshot, target).associate { it.book.id to it.status }
            assertEquals("imported", imported["book-one"])
            assertEquals("imported", imported["book-two"])
            assertTrue(imported["book-pending"] == "pending" || imported["book-pending"] == "pending_imported")

            // Two books materialised in the isolated native library, annotations readable.
            val native = NativeLibrary(File(target, "native-library"))
            assertEquals(2, native.books().size)
            assertTrue(native.books().any { it.title == "Le Premier Livre" })
            val entry = LegacyImportedIndex.read(snapshot, target).first { it.book.id == "book-one" }
            assertTrue(entry.marks.orEmpty().contains("passage noté book-one"))
            assertTrue(entry.highlights.orEmpty().contains("surligné book-one"))

            // Marker written, second run is a no-op and creates no duplicates.
            assertTrue(File(target, "automatic-copy-v2.done").isFile)
            val epubCount = target.walkTopDown().count { it.isFile && it.name.endsWith(".epub") }
            assertNull(AutomaticFlutterMigration.run(ctx))
            assertEquals(epubCount, target.walkTopDown().count { it.isFile && it.name.endsWith(".epub") })
        } finally {
            prefs.edit().clear().commit()
            src.deleteRecursively(); snapshots.deleteRecursively(); target.deleteRecursively()
        }
    }
}
