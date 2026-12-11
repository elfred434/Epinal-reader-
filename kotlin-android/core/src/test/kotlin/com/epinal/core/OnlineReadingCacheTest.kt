package com.epinal.core

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class OnlineReadingCacheTest {
    private val chapters=listOf(Chapter("1","Un"),Chapter("2","Deux"))
    @Test
    fun savesAndReadsParagraphsAndInvalidatesOnChapterListChange() {
        val root=Files.createTempDirectory("online-reading-cache").toFile()
        try {
            val cache=OnlineReadingCache(File(root,"novel-reading-cache"))
            cache.prepare("roman",chapters,false)
            cache.save("roman","1",listOf("<p>Un</p>","<p>Encore un</p>"))
            assertEquals(listOf("<p>Un</p>","<p>Encore un</p>"),cache.read("roman","1"))
            assertNull(cache.read("roman","2"))

            // Same list and refresh mode: the cached chapter survives.
            cache.prepare("roman",chapters,false)
            assertEquals(listOf("<p>Un</p>","<p>Encore un</p>"),cache.read("roman","1"))

            // A changed chapter list rebuilds the slug directory like Flutter.
            cache.prepare("roman",chapters+Chapter("3","Trois"),false)
            assertNull(cache.read("roman","1"))
            assertNull(cache.read("roman","2"))

            // Refresh mode flips also invalidate.
            cache.prepare("roman",chapters,false)
            cache.save("roman","1",listOf("<p>Un</p>"))
            cache.prepare("roman",chapters,true)
            assertNull(cache.read("roman","1"))
        } finally {root.deleteRecursively()}
    }
    @Test
    fun corruptOrUnsafeEntriesReadAsMissing() {
        val root=Files.createTempDirectory("online-reading-cache-bad").toFile()
        try {
            val cache=OnlineReadingCache(File(root,"novel-reading-cache"))
            cache.prepare("roman",chapters,false)
            File(root,"novel-reading-cache/roman/1.json").writeText("{pas une liste}")
            assertNull(cache.read("roman","1"))
            File(root,"novel-reading-cache/roman/2.json").writeText("[\"ok\", 5]")
            assertNull(cache.read("roman","2"))
            assertFailsWith<java.io.IOException> { cache.save("roman","../hors-zone",listOf("x")) }
            assertFailsWith<java.io.IOException> { cache.read("roman","../hors-zone") }
        } finally {root.deleteRecursively()}
    }
}
