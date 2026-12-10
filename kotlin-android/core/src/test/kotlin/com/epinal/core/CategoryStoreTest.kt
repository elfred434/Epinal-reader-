package com.epinal.core

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class CategoryStoreTest {
    @Test fun retainsSeedAssignmentsAndCommitsChangesAtomically() {
        val dir=Files.createTempDirectory("categories").toFile()
        try {
            val file=dir.resolve("categories.json");val s=CategoryStore(file)
            val seed=CategorySeed(listOf("Romans", "Vide"),mapOf("legacy:book-1" to listOf("Romans")))
            assertEquals(listOf("Romans"),s.state(seed).books["legacy:book-1"]);assertFalse(file.exists())
            s.create("  Études  ",seed);s.rename("Romans","Fiction",seed)
            var state=CategoryStore(file).state(seed)
            assertEquals(listOf("Fiction"),state.books["legacy:book-1"])
            s.classify("legacy:book-1",setOf("Fiction","Études"),seed)
            s.delete("Fiction",seed);state=CategoryStore(file).state(seed)
            assertEquals(listOf("Études"),state.books["legacy:book-1"])
            assertFalse("Deleted Flutter category must not be reintroduced",state.names.contains("Romans"))
            assertFalse(state.names.contains("Fiction"))
            val before=file.readBytes()
            try {s.create(" études ",seed);fail()} catch(_:java.io.IOException) {}
            assertArrayEquals(before,file.readBytes())
        } finally {dir.deleteRecursively()}
    }
    @Test fun seedsAfterNativeUseAndRefusesCorruptOverlay() {
        val dir=Files.createTempDirectory("categories").toFile()
        try {
            val file=dir.resolve("categories.json");val s=CategoryStore(file)
            s.create("Personnel")
            val seed=CategorySeed(listOf("Roman"),mapOf("legacy:one" to listOf("Roman")))
            assertTrue(s.state(seed).names.containsAll(listOf("Personnel","Roman")))
            s.classify("legacy:one",setOf("Personnel"),seed)
            assertEquals(listOf("Personnel"),s.state(seed).books["legacy:one"])
            file.writeText("not json");val before=file.readBytes()
            try {s.create("Autre",seed);fail()} catch(_:java.io.IOException) {}
            assertArrayEquals(before,file.readBytes())
        } finally {dir.deleteRecursively()}
    }

    @Test fun unassignDropsBookButKeepsCategoryNames() {
        val dir=Files.createTempDirectory("categories-remove").toFile()
        try {
            val file=dir.resolve("categories.json");val s=CategoryStore(file)
            s.create("Romans");val bid="native:"+"a".repeat(64)
            s.classify(bid,setOf("Romans"))
            val state=s.unassign(bid)
            assertTrue(state.books.isEmpty());assertEquals(listOf("Romans"),state.names)
            assertEquals(state.names,CategoryStore(file).unassign(bid).names)
            try {s.unassign("bad identity");fail()} catch(_:java.io.IOException) {}
        } finally {dir.deleteRecursively()}
    }
}
