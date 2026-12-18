package com.example.data

import java.math.BigDecimal
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DemoStockPrecisionTest {
    private val owner = SampleCatalog.demoStaff.first()
    private val item = SampleCatalog.initialProducts.first().copy(
        stockCount = 23, stockCountExact = BigDecimal("23.75"), isStockTracked = true,
        minStockThreshold = 10, minStockThresholdExact = BigDecimal.TEN
    )

    @Test fun adjustmentPreservesFractionInMovementAndProduct() = runBlocking {
        val repo = OfflineDemoTraderRepository(listOf(item))
        val movement = repo.adjustProductStock(item.id, 1, "Count", owner).getOrThrow()
        assertEquals(BigDecimal("24.75"), movement.resultingStockExact)
        assertEquals(movement.resultingStockExact, repo.getProducts().single().stockCountExact)
        assertTrue(repo.adjustProductStock(item.id, -25, "Count", owner).isFailure)
        assertEquals(BigDecimal("24.75"), repo.getProducts().single().stockCountExact)
    }

    @Test fun editedMinimumUpdatesAlertWithoutChangingStock() = runBlocking {
        val repo = OfflineDemoTraderRepository(listOf(item))
        assertFalse(item.isLowStock)
        val saved = repo.saveProduct(
            item.id, item.nameAr, item.nameEn, item.category, item.unitAr, item.unitEn,
            item.barcode, BigDecimal.TEN, BigDecimal.ONE, 25, item.stockCount,
            "Main", "", null, false, owner
        ).getOrThrow()
        assertEquals(25, saved.minStockThreshold)
        assertEquals(BigDecimal("25"), saved.minStockThresholdExact)
        assertEquals(item.stockCountExact, saved.stockCountExact)
        assertTrue(repo.getProducts().single().isLowStock)
    }
}
