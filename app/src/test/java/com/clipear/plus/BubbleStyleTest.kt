package com.clipear.plus

import org.junit.Assert.assertEquals
import org.junit.Test

class BubbleStyleTest {
    @Test fun defaults() {
        val style = BubbleStyle()
        assertEquals("#252728", style.hex)
        assertEquals(95, style.opacity)
        assertEquals(100, style.size)
        assertEquals(-1, bubbleInk(0x252728))
    }

    @Test fun retiredColors() {
        for (hex in listOf("#FF004D", "#FFF8E7", "#FFF0CC", "#FFE0B3", "#FFCBA4", null)) {
            assertEquals("#252728", BubbleStyle.resolveColor(hex))
        }
        for (hex in listOf("#B2FF00", "#4DFF00", "#00E64D", "#00FFA6")) {
            assertEquals("#00FF00", BubbleStyle.resolveColor(hex))
        }
        for (hex in bubbleColors.keys) assertEquals(hex, BubbleStyle.resolveColor(hex))
    }

    @Test fun paletteAndContrast() {
        val expected = "252728 000000 FFFFFF FF0000 FF4D00 FF9900 FFFF00 00FF00 00FFFF 00A6FF 0055FF 0000FF 4B00FF 9900FF FF00FF FF0099".split(" ").map { "#" + it }
        assertEquals(expected, bubbleColors.keys.toList())
        assertEquals(listOf(4, 4, 4, 4), bubbleColors.values.chunked(BUBBLE_COLUMNS).map { it.size })
        val dark = setOf("#252728", "#000000", "#0055FF", "#0000FF", "#4B00FF", "#9900FF")
        for (hex in expected) {
            assertEquals(hex, if (hex in dark) -1 else 0xFF111111.toInt(), bubbleInk(hex.drop(1).toInt(16)))
        }
    }
}
