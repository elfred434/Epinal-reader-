package com.epinal.core

import org.junit.Test
import kotlin.test.*
import java.nio.file.Files

class NovelProgressStoreTest {
    @Test fun seedAndChangesPreserveFlutterDataAndOtherMetadata() {
        val dir=Files.createTempDirectory("novel-progress").toFile()
        try {
            val saved="""[{"slug":"roman-un","title":"Roman","author":"Alice","chapterCount":4,"status":"ongoing","genres":["fantasy"]}]"""
            val history="""[{"slug":"roman-un","title":"Roman","number":1,"chapter":"Un","readAt":100}]"""
            val prefs=mapOf("flutter.novelreader.saved.v1" to saved,"flutter.novelreader.history.v1" to history,
                "flutter.novelreader.category.roman-un" to "favorite",
                "flutter.novelreader.read.roman-un" to "VGhpcyBpcyB0aGUgcHJlZml4IGZvciBhIGxpc3Qu![\"1\"]")
            val file=dir.resolve("progress.json");val store=NovelProgressStore(file);val seed=store.state(prefs)
            assertEquals("favorite",seed.categories["roman-un"]);assertEquals(setOf("1"),seed.reads["roman-un"]);assertEquals("Un",seed.history.single().chapter)
            val book=seed.saved.single();store.classify(book,"reading",prefs)
            assertTrue(file.readText().contains("fantasy"));assertEquals(saved,prefs["flutter.novelreader.saved.v1"])
            store.setRead(book,Chapter("2","Deux"),true,200,prefs)
            assertEquals(setOf("1","2"),store.state(prefs).reads[book.slug]);assertEquals("2",store.state().history.first().number)
            store.setRead(book,Chapter("1","Un"),false,300,prefs)
            assertEquals(setOf("2"),store.state(prefs).reads[book.slug]);assertEquals(1,store.state().history.size)
            store.classify(book,"",prefs);assertTrue(store.state(prefs).saved.isEmpty());assertEquals("",store.state(prefs).categories[book.slug])
        } finally {dir.deleteRecursively()}
    }
    @Test fun rejectsCorruptAndInvalidWritesWithoutOverwriting() {
        val dir=Files.createTempDirectory("novel-progress-invalid").toFile()
        try {
            val file=dir.resolve("progress.json");val store=NovelProgressStore(file);val book=Novel("slug","Titre","","",1)
            store.classify(book,"favorite");val bytes=file.readBytes()
            assertFailsWith<java.io.IOException> {store.classify(book,"bad")};assertContentEquals(bytes,file.readBytes())
            file.writeText("not json");val damaged=file.readBytes()
            assertFailsWith<java.io.IOException> {store.classify(book,"reading")};assertContentEquals(damaged,file.readBytes())
        } finally {dir.deleteRecursively()}
    }
    @Test fun concurrentMarksAreSerializedAndDecimalsCompareNumerically() {
        val dir=Files.createTempDirectory("novel-progress-parallel").toFile()
        try {
            val store=NovelProgressStore(dir.resolve("progress.json"));val book=Novel("roman","Titre","","",40)
            val threads=(1..30).map {n -> Thread {NovelProgressStore(dir.resolve("progress.json")).setRead(book,Chapter(n.toString(),"Chapitre $n"),true,n.toLong())}.also {it.start()}}
            threads.forEach {it.join()}
            assertEquals(30,store.state().reads[book.slug]?.size)
            store.setRead(book,Chapter("1.0","Un"),false,100)
            assertFalse("1" in store.state().reads[book.slug]!!)
            assertEquals(29,store.state().history.size)
        } finally {dir.deleteRecursively()}
    }

    @Test fun portableBackupRoundTripsAndWebBackupsMergeAtomically() {
        val dir=Files.createTempDirectory("novel-backup").toFile()
        try {
            val store=NovelProgressStore(dir.resolve("progress.json"));val book=Novel("un-roman","Mon roman","Auteur","",3)
            store.classify(book,"favorite");store.setRead(book,Chapter("1.1","Un"),true,100)
            val backup=store.exportBackup();store.setRead(book,Chapter("1.2","Deux"),true,200);store.restoreBackup(backup)
            assertEquals(setOf("1.1","1.2"),store.state().reads[book.slug]);assertEquals(2,store.state().history.size)
            val web="""{"novels":[{"slug":"second","title":"Second","totalChapters":3,"lastReadChapter":1.1,"lastReadAt":10}],"categories":{"un-roman":"finished","second":"reading"}}"""
            store.restoreBackup(web)
            assertEquals("favorite",store.state().categories[book.slug]);assertEquals("reading",store.state().categories["second"])
            assertEquals(setOf("1.1"),store.state().reads["second"]);assertEquals(2,store.state().saved.size)
            val before=dir.resolve("progress.json").readBytes()
            assertFailsWith<java.io.IOException> {store.restoreBackup("""{"format":"epinal-novelreader-1","categories":{"../../danger":"favorite"}}""")}
            assertContentEquals(before,dir.resolve("progress.json").readBytes())
        } finally {dir.deleteRecursively()}
    }

}
