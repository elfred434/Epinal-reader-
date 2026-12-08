package com.epinal.core

import org.junit.Test
import kotlin.test.*

class ReadingModeTest {
    @Test fun flutterNamesAndDefaults() {
        assertEquals(ReadingMode.longStrip,ReadingMode.fromStorage(null))
        assertEquals(ReadingMode.longStrip,ReadingMode.fromStorage("bad"))
        ReadingMode.entries.forEach {assertEquals(it,ReadingMode.fromStorage(it.name))}
    }
    @Test fun swipeDirectionThresholdsAndSelectionMode() {
        assertNull(ReadingMode.longStrip.turnForSwipe(0.0,-0.9))
        assertEquals(PageTurn.NEXT,ReadingMode.leftToRight.turnForSwipe(-0.5,0.0))
        assertEquals(PageTurn.PREVIOUS,ReadingMode.leftToRight.turnForSwipe(0.5,0.0))
        assertEquals(PageTurn.NEXT,ReadingMode.rightToLeft.turnForSwipe(0.5,0.0))
        assertEquals(PageTurn.PREVIOUS,ReadingMode.rightToLeft.turnForSwipe(-0.5,0.0))
        assertEquals(PageTurn.NEXT,ReadingMode.vertical.turnForSwipe(0.0,-0.5))
        assertEquals(PageTurn.PREVIOUS,ReadingMode.vertical.turnForSwipe(0.0,0.5))
        assertEquals(PageTurn.NEXT,ReadingMode.flipBook.turnForSwipe(-0.5,0.0))
        assertNull(ReadingMode.vertical.turnForSwipe(0.5,0.5))
        assertNull(ReadingMode.leftToRight.turnForSwipe(-0.01,0.0))
        assertNull(ReadingMode.leftToRight.turnForSwipe(Double.NaN,0.0))
    }
}
