package com.example

import com.example.model.ExpenseCategory
import com.example.model.ExpenseEntry
import com.example.ui.screens.filteredExpenseTotals
import com.example.viewmodel.TraderUiState
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Test

class FilteredExpenseTotalsTest {
    @Test
    fun reversedCurrenciesRemainVisibleWithoutContributingToTotals() {
        val state = TraderUiState()
        val reversed = ExpenseEntry("1", state.todayDate, "نقل", "Transport", ExpenseCategory.TRANSPORT,
            BigDecimal("99.75"), reversed = true)
        val rows = listOf(reversed, reversed.copy(id = "2", currency = "USD"))
        assertEquals(mapOf("ILS" to BigDecimal.ZERO, "USD" to BigDecimal.ZERO), filteredExpenseTotals(rows))
        val reversedOnly = state.copy(expenses = rows)
        assertEquals(0.0, reversedOnly.totalExpensesIls, 0.0)
        assertEquals(0.0, reversedOnly.shiftExpensesIls, 0.0)

        val mixed = rows + reversed.copy(id = "3", amountExact = BigDecimal("4.25"), reversed = false)
        assertEquals(mapOf("ILS" to BigDecimal("4.25"), "USD" to BigDecimal.ZERO), filteredExpenseTotals(mixed))
    }
}
