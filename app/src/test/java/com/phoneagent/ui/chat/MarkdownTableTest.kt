package com.phoneagent.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownTableTest {

    @Test
    fun parsesPipeTableWithBoldAndCodeCells() {
        val segments = splitMarkdown(
            """
            | 名称 | 说明 |
            | --- | --- |
            | **A** | `code` |
            """.trimIndent()
        )

        val table = segments.filterIsInstance<MdSegment.Table>().single()
        assertEquals(listOf("名称", "说明"), table.header)
        assertEquals(listOf("**A**", "`code`"), table.rows.single())
    }

    @Test
    fun parsesTableWithoutLeadingOrTrailingPipes() {
        val table = splitMarkdown(
            """
            名称 | 说明
            :--- | ---:
            A | B
            """.trimIndent()
        ).filterIsInstance<MdSegment.Table>().single()

        assertEquals(listOf("名称", "说明"), table.header)
        assertEquals(listOf("A", "B"), table.rows.single())
    }

    @Test
    fun keepsEscapedPipeAndPipeInsideCodeSpanInOneCell() {
        val table = splitMarkdown(
            """
            | 表达式 | 说明 |
            | --- | --- |
            | a \| b | `x | y` |
            """.trimIndent()
        ).filterIsInstance<MdSegment.Table>().single()

        assertEquals(listOf("a | b", "`x | y`"), table.rows.single())
    }

    @Test
    fun tableHeaderAloneIsRecognizedDuringStreaming() {
        val segments = splitMarkdown(
            """
            | 名称 | 说明 |
            | --- | --- |
            """.trimIndent()
        )
        assertTrue(segments.any { it is MdSegment.Table })
        assertEquals(0, (segments.single() as MdSegment.Table).rows.size)
    }
}
