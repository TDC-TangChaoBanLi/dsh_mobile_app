/**
 * 文件作用：校验 SSE 解析器对多行 data、注释与空行分帧的处理。
 */
package com.dshmobile.app

import com.dshmobile.app.core.net.SseFrame
import com.dshmobile.app.core.net.SseParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SseParserTest {
    @Test
    fun parsesOneEvent() {
        val frames = mutableListOf<SseFrame>()
        val parser = SseParser { frames += it }
        parser.accept("event: dsh")
        parser.accept("id: 123")
        parser.accept("data: {\"a\":1}")
        parser.accept("")
        assertEquals(1, frames.size)
        assertEquals("dsh", frames[0].event)
        assertEquals("123", frames[0].id)
        assertEquals("{\"a\":1}", frames[0].data)
    }

    @Test
    fun joinsMultipleDataLinesAndIgnoresComments() {
        val frames = mutableListOf<SseFrame>()
        val parser = SseParser { frames += it }
        parser.accept(": ping")
        parser.accept("data: line1")
        parser.accept("data: line2")
        parser.accept("")
        assertEquals(1, frames.size)
        assertEquals("line1\nline2", frames[0].data)
    }

    @Test
    fun dispatchesOnlyCompleteFrames() {
        val frames = mutableListOf<SseFrame>()
        val parser = SseParser { frames += it }
        parser.accept("data: partial")
        assertTrue(frames.isEmpty())
        parser.finish()
        assertEquals(1, frames.size)
    }
}
