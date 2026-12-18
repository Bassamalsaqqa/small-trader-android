package com.example.ui.screens

import com.example.model.PurchaseBill
import com.example.model.PurchaseLineItem
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Test

class PurchasesFilterTest {
    @Test
    fun countsAndDisplayedRowsUseExactPendingLines() {
        val text = PurchaseBill(id = "text", supplierId = "s", billNumber = "1", totalExact = BigDecimal.ONE)
        val part = PurchaseLineItem(productId = "p", quantityExact = BigDecimal("0.5"), unitCostExact = BigDecimal.ONE)
        val complete = part.copy(remainingQuantityExact = BigDecimal.ZERO)
        val bills = listOf(
            text,
            text.copy(id = "fraction", expectedProductId = "p", expectedQuantityExact = BigDecimal("0.5")),
            text.copy(id = "multi", lines = listOf(complete, part.copy(id = "two"))),
            text.copy(id = "returned", lines = listOf(complete), isReceived = true)
        )

        fun ids(filter: PurchasesFilter) = bills.filter(filter::matches).map { it.id }
        assertEquals(listOf("fraction", "multi"), ids(PurchasesFilter.AWAITING_RECEIPT))
        assertEquals(listOf("text"), ids(PurchasesFilter.TEXT_ONLY))
        assertEquals(listOf("returned"), ids(PurchasesFilter.RECEIVED))
    }

    @Test
    fun outstandingBalancesNeverCombineDifferentCurrencies() {
        val bill = PurchaseBill(id = "1", supplierId = "s", billNumber = "1", totalExact = BigDecimal("100"))
        val rows = listOf(
            bill.copy(serverOutstandingExact = BigDecimal("71.000001")),
            bill.copy(id = "2", currency = "USD", returnedExact = BigDecimal("20")),
            bill.copy(id = "3", currency = "USD", paidExact = BigDecimal("75")),
            bill.copy(id = "4", status = "draft"),
            bill.copy(id = "5", status = "void", serverOutstandingExact = BigDecimal.TEN),
            bill.copy(id = "6", currency = "JOD", returnedExact = BigDecimal("100"))
        )
        assertEquals(mapOf("ILS" to BigDecimal("71.000001"), "USD" to BigDecimal("105")), openPayablesByCurrency(rows))
        assertEquals(emptyMap<String, BigDecimal>(), openPayablesByCurrency(rows.takeLast(3)))
    }
}
