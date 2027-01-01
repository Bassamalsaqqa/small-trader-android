package com.example.data.mobile.assistant

import com.example.ui.assistant.*
import org.junit.Assert.*
import org.junit.Test

class SaleCodesTest {
    @Test fun missingDuplicateAndUnsafeCodesAreNotHints() {
        assertEquals(mapOf("A" to "ST-502"), uniqueCodes(listOf("A" to "ST-502", "B" to null,
            "C" to "ST-303", "D" to "st-303", "E" to "x", "E" to "y", "F" to "x\u202e",
            "G" to "01JSZX6QRP3T8X14AA00000009")))
    }

    @Test fun partialDirectoryAndEmbeddedIdentifiersCannotMislead() {
        val a = "01JSZX6QRP3T8X14AA00000001"
        val b = "01JSZX6QRP3T8X14AA00000002"
        val codes = SaleCodes(customers = mapOf(b to "C2"))
        for (name in listOf("Shop", "متجر")) {
            val missing = saleCaptions(listOf("$name · $a", "$name · $b"), "customer", codes)
            assertTrue(missing.none { it.selectable })
            assertEquals(name, missing.first().text)
            for (field in listOf("customer", "product")) {
                val tricky = saleCaptions(listOf("$name · $b · Branch · $a"), field, codes).single()
                assertEquals(SaleCaption("$name · Branch", false), tricky)
            }
        }
    }

    @Test fun literalNameCannotImpersonateAnotherCaption() {
        val a = "01JSZX6QRP3T8X14AA00000001"
        val b = "01JSZX6QRP3T8X14AA00000002"
        for (name in listOf("Shop", "متجر")) {
            for (field in listOf("customer", "product")) {
                val suffix = if (field == "product") " · C2" else ""
                val captions = saleCaptions(listOf("$name · C2 · $a", "$name · $b$suffix", "Unique · $a"),
                    field, SaleCodes(customers = mapOf(b to "C2")))
                assertEquals(listOf(false, false, true), captions.map { it.selectable })
            }
        }
    }
}
