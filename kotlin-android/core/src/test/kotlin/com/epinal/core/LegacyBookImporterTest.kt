package com.epinal.core

import org.json.JSONObject
import org.junit.Test
import java.nio.file.Files
import kotlin.test.*

class LegacyBookImporterTest {
    @Test fun `imports readable copies preserves identities and resumes safely`() {
        val root=Files.createTempDirectory("epinal-legacy-import").toFile()
        try {
            val source=root.resolve("app_flutter"); val books=source.resolve("books"); books.mkdirs()
            val data=EpubBuilder.build(Novel("roman","Titre EPUB","Auteur","",1),CollectedNovel(listOf(Chapter("1","Un")),mapOf("1" to listOf("Texte"))))
            books.resolve("one.epub").writeBytes(data); books.resolve("two.epub").writeBytes(data)
            val index="""[{"id":"one","title":"Titre original","cfi":"epubcfi(/6/2)","categories":["Favoris"]},{"id":"two","title":"Même fichier"},{"id":"pending","title":"En attente","onlineSlug":"roman","onlinePending":true},{"id":"missing","title":"Absent"}]"""
            val prefs=TypedPreferences.encode(mapOf("flutter.library.v2" to index,"flutter.highlights.one" to "annotations originales"))
            val snapshot=LegacySnapshot.create(source,prefs,root.resolve("backup"))
            val target=root.resolve("kotlin")
            assertFails { LegacyBookImporter.importCopies(snapshot,target) { if (it == 1) error("interruption simulée") } }
            val result=LegacyBookImporter.importCopies(snapshot,target)
            assertEquals(2,result.imported); assertEquals(1,result.pending); assertEquals(1,result.problems)
            val one=JSONObject(target.resolve("records/one.json").readText())
            val two=JSONObject(target.resolve("records/two.json").readText())
            assertEquals(one.getString("nativeId"),two.getString("nativeId"))
            assertTrue(one.getString("legacyJson").contains("epubcfi"))
            assertEquals("pending",JSONObject(target.resolve("records/pending.json").readText()).getString("status"))
            assertEquals("missing_file",JSONObject(target.resolve("records/missing.json").readText()).getString("status"))
            assertEquals("annotations originales",TypedPreferences.decode(snapshot.resolve("preferences.json").readText())["flutter.highlights.one"])
            assertContentEquals(data,books.resolve("one.epub").readBytes())
            assertEquals(1,NativeLibrary(target.resolve("native-library")).books().size)
            val listed=LegacyImportedIndex.read(snapshot,target)
            assertEquals(4,listed.size)
            assertEquals("Titre original",listed[0].book.title)
            assertEquals("annotations originales",listed[0].highlights)
            assertEquals(listed[0].nativeId,listed[1].nativeId)
            assertEquals("pending",listed[2].status)
            assertEquals(result,LegacyBookImporter.importCopies(snapshot,target))
        } finally {root.deleteRecursively()}
    }
    @Test fun `refuses changing snapshot and target overlap`() {
        val root=Files.createTempDirectory("epinal-legacy-import-safe").toFile()
        try {
            val source=root.resolve("app_flutter").apply { mkdirs() }
            val snapshot=LegacySnapshot.create(source,TypedPreferences.encode(emptyMap<String,Any>()),root.resolve("backup"))
            assertFails { LegacyBookImporter.importCopies(snapshot,snapshot.resolve("target")) }
            val target=root.resolve("kotlin").apply { mkdirs() }; target.resolve("keep").writeText("important")
            assertFails { LegacyBookImporter.importCopies(snapshot,target) }
            assertEquals("important",target.resolve("keep").readText())
        } finally {root.deleteRecursively()}
    }
    @Test fun `journal cannot be reused with a different snapshot`() {
        val root=Files.createTempDirectory("epinal-legacy-import-mismatch").toFile()
        try {
            val source=root.resolve("app_flutter").apply { mkdirs() }
            val one=LegacySnapshot.create(source,TypedPreferences.encode(mapOf("x" to "first")),root.resolve("backup1"))
            val two=LegacySnapshot.create(source,TypedPreferences.encode(mapOf("x" to "second")),root.resolve("backup2"))
            val target=root.resolve("import")
            LegacyBookImporter.importCopies(one,target)
            val before=target.resolve("migration.json").readText()
            assertFails { LegacyBookImporter.importCopies(two,target) }
            assertEquals(before,target.resolve("migration.json").readText())
        } finally {root.deleteRecursively()}
    }
}
