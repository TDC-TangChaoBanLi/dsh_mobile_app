/**
 * 文件作用：校验下载文件名清洗与重名编号。
 */
package com.dshmobile.app

import com.dshmobile.app.feature.instance.DownloadNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadNamesTest {
    @Test
    fun removesPathsAndInvalidCharacters() {
        assertEquals("report.pdf", DownloadNames.sanitize("../folder/report.pdf"))
        assertEquals("b_c_.txt", DownloadNames.sanitize("a/b:c*.txt"))
        assertEquals("download", DownloadNames.sanitize(null))
        assertEquals("download", DownloadNames.sanitize("   "))
        assertEquals("download", DownloadNames.sanitize(".."))
    }

    @Test
    fun keepsExtensionWhenTruncating() {
        val name = DownloadNames.sanitize("x".repeat(300) + ".pdf")
        assertTrue(name.endsWith(".pdf"))
        assertTrue(name.length <= 120)
    }

    @Test
    fun appendsSequenceBeforeExtension() {
        val existing = mutableSetOf("report.pdf", "report (1).pdf")
        assertEquals("report (2).pdf", DownloadNames.unique("report.pdf") { it in existing })
        assertEquals("report.tar (1).gz", DownloadNames.unique("report.tar.gz") { it == "report.tar.gz" })
        assertEquals("fresh.txt", DownloadNames.unique("fresh.txt") { false })
    }

    @Test
    fun sanitizedResultIsSafe() {
        val name = DownloadNames.sanitize("../a:b*c?.txt")
        assertFalse(name.contains('/'))
        assertFalse(name.contains('\\'))
        assertFalse(name.contains(':'))
        assertFalse(name.contains('*'))
        assertFalse(name.contains('?'))
    }
}
