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

}
