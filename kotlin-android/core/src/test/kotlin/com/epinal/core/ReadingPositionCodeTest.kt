package com.epinal.core

import org.junit.Test
import java.nio.file.Files
import kotlin.test.*

class ReadingPositionCodeTest {
    // Format emitted by Dart jsonEncode/base64Url/sha256 for the Flutter test fixture.
    private val reference="EPINAL1.eyJoIjoiYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYSIsImMiOiJlcHViY2ZpKC82LzQhLzQvMjoxMSkiLCJwIjowLjYzfQ.da8a79106293"
    @Test fun `decodes Flutter reference and roundtrips Kotlin code`() {
        val expected=ReadingPositionCode("a".repeat(64),"epubcfi(/6/4!/4/2:11)",0.63)
        assertEquals(expected,ReadingPositionCode.decode(" \n$reference \n"))
        assertEquals(expected,ReadingPositionCode.decode(expected.encode()))
    }
    @Test fun `rejects changed checksum and malformed position`() {
        assertFails {ReadingPositionCode.decode(reference.dropLast(1)+if(reference.last()=='0') "1" else "0")}
        assertFails {ReadingPositionCode.decode("x".repeat(12001))}
        assertFails {ReadingPositionCode("a".repeat(64),"epubcfi(\u0000)",0.2).encode()}
        assertFails {ReadingPositionCode("a".repeat(64),"epubcfi(/6/2)",Double.NaN).encode()}
    }
    @Test fun `different edition cannot validate position`() {
        val dir=Files.createTempDirectory("epinal-position").toFile()
        try {
            val file=dir.resolve("book.epub");file.writeText("identical edition")
            val code=ReadingPositionCode(ReadingPositionCode.hashFile(file),"epubcfi(/6/2)",0.5)
            assertEquals(code,ReadingPositionCode.decode(code.encode()).verifyFile(file))
            file.appendText("changed")
            assertFails {ReadingPositionCode.decode(code.encode()).verifyFile(file)}
        } finally {dir.deleteRecursively()}
    }
}
