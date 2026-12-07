package com.epinal.core

import org.junit.Test
import java.nio.file.Files
import kotlin.test.*

class LegacyMigrationPlanTest {
    @Test fun `inspect preserves old fields and distinguishes missing unsupported and pending`() {
        val root=Files.createTempDirectory("epinal-plan").toFile()
        try {
            val source=root.resolve("app_flutter"); val books=source.resolve("books"); books.mkdirs()
            val novel=Novel("roman","Titre dans EPUB","Auteur","",1)
            books.resolve("good.epub").writeBytes(EpubBuilder.build(novel,CollectedNovel(listOf(Chapter("1","Un")),mapOf("1" to listOf("Texte")))))
            books.resolve("bad.epub").writeText("not an epub")
            val index="""[{"id":"good","title":"Titre modifié","cfi":"epubcfi(/6/2)","categories":["Amis"],"unknown":42},{"id":"bad","title":"Illisible"},{"id":"missing","title":"Absent"},{"id":"pending","title":"À venir","onlineSlug":"roman","onlinePending":true}]"""
            val prefs=TypedPreferences.encode(mapOf("flutter.library.v2" to index, "flutter.marks.good" to "[]"))
            val snapshot=LegacySnapshot.create(source,prefs,root.resolve("backup"))
            val plan=LegacyMigrationPlanner.inspect(snapshot)
            assertEquals(listOf(LegacyBookStatus.READY,LegacyBookStatus.UNSUPPORTED,LegacyBookStatus.MISSING_FILE,LegacyBookStatus.PENDING_ONLINE),plan.books.map { it.status })
            assertFalse(plan.allFilesAccountedFor)
            assertEquals("Titre modifié",plan.books[0].book.title)
            assertEquals("epubcfi(/6/2)",plan.books[0].book.cfi)
            assertTrue(plan.books[0].book.originalJson.contains("unknown"))
            assertEquals(2,plan.preferenceCount)
            assertEquals(index,TypedPreferences.decode(snapshot.resolve("preferences.json").readText())["flutter.library.v2"])
        } finally {root.deleteRecursively()}
    }
    @Test fun `preflight refuses altered snapshot without modifying source`() {
        val root=Files.createTempDirectory("epinal-plan-bad").toFile()
        try {
            val source=root.resolve("app_flutter"); source.mkdirs(); source.resolve("data").writeText("source")
            val snapshot=LegacySnapshot.create(source,TypedPreferences.encode(emptyMap<String, Any>()),root.resolve("backup"))
            snapshot.resolve("app_flutter/data").writeText("broken")
            assertFails { LegacyMigrationPlanner.inspect(snapshot) }
            assertEquals("source",source.resolve("data").readText())
        } finally {root.deleteRecursively()}
    }
}
