package com.maksforge.larder.picker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DocumentIdTest {
    @Test
    fun `an id comes back as it was`() {
        for (path in listOf(
            emptyList(),
            listOf("Photos"),
            listOf("a b", "100% & #1?", "zażółć", "...", ".hidden", "a\\b"),
        )) {
            val id = DocumentId("server", path)
            assertEquals(id, DocumentId.parse(id.toString()))
        }
    }

    @Test
    fun `nothing that leaves its folder is an id`() {
        for (text in listOf(
            "",
            "/",
            "server/",
            "/etc",
            "server//a",
            "server/..",
            "server/a/../b",
            "server/.",
            "..",
            "server/a\u0000",
        )) {
            assertNull(text, DocumentId.parse(text))
        }
    }
}
