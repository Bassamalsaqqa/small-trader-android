package com.example

import com.example.ui.screens.displayTotal
import com.example.data.CurrentAuthScope
import com.example.data.OfflineDemoTraderRepository
import com.example.data.TraderRepository
import com.example.data.mobile.contract.ClientUuid
import com.example.data.mobile.contract.MoneyAmount
import com.example.data.mobile.contract.NonnegativeDecimalQuantity
import com.example.data.mobile.contract.PositiveDecimalQuantity
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.readclient.ProductBaseUnit
import com.example.data.mobile.readclient.ProductCatalogItem
import com.example.data.mobile.readclient.ProductDefaultUnit
import com.example.data.mobile.readclient.ProductLookupBatchResult
import com.example.data.mobile.readclient.ProductPackagingUnit
import com.example.model.*
import com.example.viewmodel.TraderUiState
import com.example.viewmodel.TraderViewModel
import java.math.BigDecimal
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SaleDraftIntentRegressionTest {
    private val companyUlid = ServerUlid("01ARZ3NDEKTSV4RRFFQ69G5C01")
    private val actorUlid = ServerUlid("01ARZ3NDEKTSV4RRFFQ69G5A01")
    private val warehouseUlid = ServerUlid("01ARZ3NDEKTSV4RRFFQ69G5W01")
    private val productUlid = ServerUlid("01ARZ3NDEKTSV4RRFFQ69G5P01")
    private val unitUlid = ServerUlid("01ARZ3NDEKTSV4RRFFQ69G5D01")
    private val productUnitUlid = ServerUlid("01ARZ3NDEKTSV4RRFFQ69G5M01")

    private data class Harness(
        val vm: TraderViewModel,
        val serverItems: MutableMap<String, ProductCatalogItem>
    )

    private fun harness(production: Boolean = true): Harness {
        val demo = OfflineDemoTraderRepository()
        val serverItems = LinkedHashMap<String, ProductCatalogItem>()
        val repo = object : TraderRepository by demo {
            override fun getCurrentSession(): UserSession {
                val session = demo.getCurrentSession()
                if (!production) return session
                return session.copy(
                    isDemoSession = false,
                    permissions = setOf("sales.invoice.create", "customers.view")
                )
            }
            override fun activeWarehouseId(): String? = if (production) warehouseUlid.value else null
            override fun activeWarehouseName(): String? = if (production) "Main Warehouse" else null
            override fun currentAuthScopeSnapshot(): CurrentAuthScope? = if (production) {
                CurrentAuthScope(
                    companyId = companyUlid,
                    actorId = actorUlid,
                    deviceId = ClientUuid("550e8400-e29b-41d4-a716-446655440000"),
                    token = "prod-test-token",
                    generation = 1L
                )
            } else null

            override suspend fun lookupProductsByIds(
                productIds: List<String>,
                warehouseId: String?
            ): Result<ProductLookupBatchResult> = Result.success(
                ProductLookupBatchResult(
                    companyId = companyUlid,
                    warehouseId = ServerUlid(warehouseId ?: warehouseUlid.value),
                    requestedIds = productIds.distinct().map { ServerUlid(it) },
                    productsById = productIds.distinct().mapNotNull { id ->
                        serverItems[id]?.let { id to it }
                    }.toMap()
                )
            )
        }
        return Harness(TraderViewModel(repo), serverItems)
    }

    private fun toCatalogItem(product: Product): ProductCatalogItem {
        val unitId = ServerUlid(product.productUnitId ?: productUnitUlid.value)
        val price = MoneyAmount((product.priceExact ?: BigDecimal("12.50")).toPlainString())
        val conv = PositiveDecimalQuantity(
            product.conversionToBaseExact.takeIf { it > BigDecimal.ZERO } ?: BigDecimal.ONE
        )
        return ProductCatalogItem(
            id = ServerUlid(product.id),
            sku = product.sku ?: "SKU-${product.id.takeLast(6)}",
            barcode = product.barcode,
            name = product.nameEn,
            unitPrice = price,
            taxRate = null,
            taxRateId = null,
            isTracked = product.isStockTracked,
            availableQuantity = NonnegativeDecimalQuantity(product.stockCountExact.max(BigDecimal.ZERO)),
            baseUnit = ProductBaseUnit(unitUlid, "EA", product.unitAr),
            defaultUnit = ProductDefaultUnit(unitUlid, unitId, conv, price),
            units = listOf(
                ProductPackagingUnit(
                    productUnitId = unitId,
                    unitId = unitUlid,
                    code = product.unitEn,
                    name = product.unitAr,
                    conversionToBase = conv,
                    isBase = conv.value.compareTo(BigDecimal.ONE) == 0,
                    isDefaultSale = true,
                    salePrice = price
                )
            )
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun state(vm: TraderViewModel): MutableStateFlow<TraderUiState> =
        TraderViewModel::class.java.getDeclaredField("_uiState").apply { isAccessible = true }
            .get(vm) as MutableStateFlow<TraderUiState>

    private fun seed(
        h: Harness,
        quantity: String = "0.333",
        isTracked: Boolean = false,
        stock: String = "0"
    ): Product {
        val flow = state(h.vm)
        val template = flow.value.products.first()
        val product = template.copy(
            id = productUlid.value,
            productUnitId = productUnitUlid.value,
            conversionToBaseExact = BigDecimal.ONE,
            priceExact = BigDecimal("12.50"),
            isStockTracked = isTracked,
            stockCountExact = BigDecimal(stock),
            stockCount = BigDecimal(stock).toInt(),
            taxRateId = null,
            taxRateExact = BigDecimal.ZERO,
            saleCurrencyMinorUnits = 4
        )
        h.serverItems[product.id] = toCatalogItem(product)
        flow.value = flow.value.copy(
            products = listOf(product),
            basket = listOf(BasketItem(product, BigDecimal(quantity))),
            selectedCustomerId = flow.value.customers.first().id,
            customerNote = "Keep party note",
            discountPreset = DiscountPreset.NONE,
            customDiscountText = ""
        )
        assertTrue(flow.value.basket.first().hasResolvedTax)
        return product
    }

    @Test fun productionSaveResumePreservesExactEconomicsAndParty() {
        // Rounded down, rounded up, sub-cent, and plain two-decimal totals.
        for (quantity in listOf("0.333", "0.3335", "0.0001", "2")) {
            val h = harness()
            seed(h, quantity)
            val before = h.vm.uiState.value
            assertFalse(before.currentSession.isDemoSession)
            assertEquals(BigDecimal(quantity), before.basket.single().quantity)
            assertEquals(BigDecimal("12.50"), before.basket.single().unitPriceExact)
            if (quantity == "0.333") {
                assertEquals(0, BigDecimal("4.1625").compareTo(before.basketSubtotalExact))
                assertEquals(4.16, before.basketNetTotalIls, 0.0)
            }
            assertTrue(h.vm.saveCurrentBasketAsDraft())
            val draft = h.vm.uiState.value.savedDrafts.first()
            assertEquals(before.basketNetTotalExact, draft.netTotalExact)
            if (quantity == "0.0001") {
                assertEquals(0.0, draft.netTotalIls, 0.0)
                assertEquals("\u2066< 0.01 JOD\u2069", draft.displayTotal("JOD", AppLanguage.AR))
            }
            h.vm.clearBasket()
            assertTrue(runBlocking { h.vm.resumeSaleDraftAsync(draft.id).isSuccess })
            val after = h.vm.uiState.value
            assertEquals(DiscountPreset.NONE, after.discountPreset)
            assertEquals("", after.customDiscountText)
            assertEquals(before.basket.single().lineId, after.basket.single().lineId)
            assertEquals(before.basket.single().quantity, after.basket.single().quantity)
            assertEquals(before.basket.single().unitPriceExact, after.basket.single().unitPriceExact)
            assertEquals(before.basketSubtotalExact, after.basketSubtotalExact)
            assertEquals(before.basketNetTotalExact, after.basketNetTotalExact)
            assertEquals(before.selectedCustomerId, after.selectedCustomerId)
            assertEquals(before.customerNote, after.customerNote)
            assertFalse(after.hasUnsupportedProductionDiscount)
        }
    }

    @Test fun liveDraftNeverStoresAnAutomaticDirectoryNameAndKeepsTheUnresolvedPartyOnResume() {
        val h = harness()
        seed(h)
        val flow = state(h.vm)
        val before = flow.value
        val customer = requireNotNull(before.selectedCustomer)
        assertTrue(h.vm.saveCurrentBasketAsDraft())
        val draft = flow.value.savedDrafts.single()
        assertEquals("Sale Draft", draft.titleEn)
        assertEquals("مسودة بيع", draft.titleAr)
        assertFalse(flow.value.lastScannedBannerEn.orEmpty().contains(customer.nameEn))
        assertFalse(flow.value.lastScannedBannerAr.orEmpty().contains(customer.nameAr))
        flow.value = flow.value.copy(customers = emptyList())
        assertTrue(runBlocking { h.vm.resumeSaleDraftAsync(draft.id).isSuccess })
        assertEquals(customer.id, flow.value.selectedCustomerId)
        assertTrue(flow.value.needsCustomerDecision)
        assertEquals(before.customerNote, flow.value.customerNote)
        assertEquals(before.basket.single().lineId, flow.value.basket.single().lineId)
        assertTrue(h.vm.saveCurrentBasketAsDraft())
        val held = flow.value.savedDrafts.single()
        assertEquals(customer.id, held.customerId)
        assertEquals(before.customerNote, held.customerNote)
        assertEquals("Sale Draft", held.titleEn)
        assertEquals("مسودة بيع", held.titleAr)
    }

    @Test fun linkedCustomTitleStaysOutOfSaveUpdateAndResumeBanners() {
        val h = harness()
        val product = seed(h, "2", isTracked = true, stock = "10")
        val flow = state(h.vm)
        val title = "Tariq pickup"
        fun assertPrivateBanner() {
            assertFalse(requireNotNull(flow.value.lastScannedBannerAr).contains(title))
            assertFalse(requireNotNull(flow.value.lastScannedBannerEn).contains(title))
        }
        assertTrue(h.vm.saveCurrentBasketAsDraft(title))
        assertPrivateBanner()
        val draft = flow.value.savedDrafts.single()
        flow.value = flow.value.copy(customers = emptyList())
        h.serverItems[product.id] = toCatalogItem(product.copy(stockCountExact = BigDecimal.ONE))
        assertTrue(runBlocking { h.vm.resumeSaleDraftAsync(draft.id, allowInsufficientStock = true).isSuccess })
        assertEquals(draft.id, flow.value.activeRecoveryDraftId)
        assertTrue(h.vm.saveCurrentBasketAsDraft())
        assertPrivateBanner()
        val updated = flow.value.savedDrafts.single()
        assertEquals(draft.id, updated.id)
        assertEquals(draft.customerId, updated.customerId)
        assertEquals(title, updated.titleEn)
        h.serverItems[product.id] = toCatalogItem(product)
        assertTrue(runBlocking { h.vm.resumeSaleDraftAsync(updated.id).isSuccess })
        assertPrivateBanner()
        assertTrue(flow.value.needsCustomerDecision)
        assertEquals(draft.customerId, flow.value.selectedCustomerId)
    }

    @Test fun changingOrClearingAnUnavailablePartyDropsItsRecoveryTitle() {
        for (clear in listOf(false, true)) {
            val h = harness()
            val product = seed(h, "2", isTracked = true, stock = "10")
            val flow = state(h.vm)
            val original = requireNotNull(flow.value.selectedCustomer)
            val title = "Tariq pickup / استلام طارق"
            assertTrue(h.vm.saveCurrentBasketAsDraft(title))
            val draft = flow.value.savedDrafts.single()
            flow.value = flow.value.copy(customers = emptyList())
            h.serverItems[product.id] = toCatalogItem(product.copy(stockCountExact = BigDecimal.ONE))
            assertTrue(runBlocking { h.vm.resumeSaleDraftAsync(draft.id, allowInsufficientStock = true).isSuccess })
            val unresolved = flow.value
            assertEquals(draft.id, unresolved.activeRecoveryDraftId)
            assertEquals(original.id, unresolved.selectedCustomerId)
            assertTrue(unresolved.needsCustomerDecision)
            val replacement = if (clear) null else original.copy(
                id = "01JCV8X9M5T2V3V4W5X6Y7Z891", nameAr = "هدى", nameEn = "Huda", isDetailLoaded = true
            )
            h.vm.assignCustomerToSale(replacement)
            assertFalse(flow.value.needsCustomerDecision)
            assertEquals(replacement?.id, flow.value.selectedCustomerId)
            assertEquals(unresolved.basket, flow.value.basket)
            assertEquals(draft, flow.value.savedDrafts.single())
            assertTrue(h.vm.saveCurrentBasketAsDraft())
            val saved = flow.value.savedDrafts.single()
            assertEquals(draft.id, saved.id)
            assertEquals(replacement?.id, saved.customerId)
            assertEquals(draft.customerNote, saved.customerNote)
            assertEquals(if (clear) "Draft: Keep party note" else "Sale Draft", saved.titleEn)
            assertEquals(if (clear) "مسودة: Keep party note" else "مسودة بيع", saved.titleAr)
        }
    }

    @Test fun explicitUnsupportedDiscountSurvivesAndStillBlocksPosting() {
        for (preset in listOf(DiscountPreset.CUSTOM_ILS, DiscountPreset.PERCENT_10)) {
            val h = harness()
            seed(h)
            val flow = state(h.vm)
            flow.value = flow.value.copy(discountPreset = preset, customDiscountText = "0.001")
            val expected = flow.value.basketNetTotalExact
            assertTrue(h.vm.saveCurrentBasketAsDraft())
            val saved = h.vm.uiState.value.savedDrafts.first()
            assertEquals(expected, saved.netTotalExact)
            assertTrue(saved.hasExplicitDiscountIntent)
            val draftId = saved.id
            h.vm.clearBasket()
            assertTrue(runBlocking { h.vm.resumeSaleDraftAsync(draftId).isSuccess })
            assertEquals(preset, h.vm.uiState.value.discountPreset)
            assertEquals("0.001", h.vm.uiState.value.customDiscountText)
            assertTrue(h.vm.uiState.value.hasUnsupportedProductionDiscount)
            val invoices = h.vm.uiState.value.invoices
            assertNull(h.vm.uiState.value.checkoutErrorMessage)
            h.vm.completeCashSale()
            val blocked = h.vm.uiState.value
            assertEquals(invoices, blocked.invoices)
            assertEquals(
                "Discounts are not supported in the current POS version — please remove the discount to proceed",
                blocked.checkoutErrorEn
            )
            assertEquals(
                "الخصومات غير مدعومة في إصدار نقطة البيع الحالي — يرجى إزالة الخصم للمتابعة",
                blocked.checkoutErrorMessage
            )
        }
    }

    @Test fun legacyDemoImplicitDiscountRemainsSupportedButProductionNeverInfersIt() {
        // Explicit demo legacy draft without warehouseId continues to infer implicit discount.
        val demoH = harness(production = false)
        seed(demoH, "2")
        val demoFlow = state(demoH.vm)
        val demoLegacy = SaleDraft(
            "legacy", "قديم", "Legacy", "", demoFlow.value.basket,
            subtotalIls = 25.0, netTotalIls = 24.0
        )
        demoFlow.value = demoFlow.value.copy(savedDrafts = listOf(demoLegacy), basket = emptyList())
        assertTrue(demoH.vm.resumeSaleDraft(demoLegacy.id))
        assertEquals(DiscountPreset.CUSTOM_ILS, demoH.vm.uiState.value.discountPreset)

        // Production draft without explicit warehouseId fails closed and stays retained.
        val prodH = harness(production = true)
        seed(prodH, "2")
        val prodFlow = state(prodH.vm)
        val missingWhLegacy = SaleDraft(
            "legacy_no_wh", "قديم", "Legacy", "", prodFlow.value.basket,
            subtotalIls = 25.0, netTotalIls = 24.0, warehouseId = null
        )
        prodFlow.value = prodFlow.value.copy(savedDrafts = listOf(missingWhLegacy), basket = emptyList())
        assertTrue(runBlocking { prodH.vm.resumeSaleDraftAsync(missingWhLegacy.id).isFailure })
        assertTrue(prodFlow.value.basket.isEmpty())
        assertEquals(listOf(missingWhLegacy), prodFlow.value.savedDrafts)

        // Production draft WITH valid warehouseId never infers implicit discount from display rounding.
        val withWhDraft = missingWhLegacy.copy(id = "legacy_with_wh", warehouseId = warehouseUlid.value)
        prodFlow.value = prodFlow.value.copy(savedDrafts = listOf(withWhDraft))
        assertTrue(runBlocking { prodH.vm.resumeSaleDraftAsync(withWhDraft.id).isSuccess })
        assertEquals(DiscountPreset.NONE, prodH.vm.uiState.value.discountPreset)
    }

    @Test fun legacyZeroHasNoExactSnapshotAndNoInferredDigits() {
        val h = harness()
        seed(h, "0.0001")
        val draft = SaleDraft("old", "قديم", "Old", "", state(h.vm).value.basket, netTotalIls = 0.0)
        assertNull(draft.netTotalExact)
        assertEquals("Saved rounded total \u20660.00 JOD\u2069", draft.displayTotal("JOD", AppLanguage.EN))
        val discounted = draft.copy(netTotalExact = BigDecimal.ZERO, hasExplicitDiscountIntent = true)
        assertEquals("\u20660.00 JOD\u2069", discounted.displayTotal("JOD", AppLanguage.EN))
    }

    @Test fun newlySavedDemoDraftDoesNotInventDiscountFromDisplayRounding() {
        val h = harness(false)
        seed(h)
        assertTrue(h.vm.saveCurrentBasketAsDraft())
        assertTrue(h.vm.resumeSaleDraft(h.vm.uiState.value.savedDrafts.first().id))
        assertEquals(DiscountPreset.NONE, h.vm.uiState.value.discountPreset)
    }

    @Test fun holdAndSubmissionBlockDraftSaveAndResumeWithoutMutations() {
        val h = harness()
        seed(h)
        assertTrue(h.vm.saveCurrentBasketAsDraft())
        val id = h.vm.uiState.value.savedDrafts.first().id
        seed(h)
        val flow = state(h.vm)
        for (hold in listOf(true, false)) {
            flow.value = flow.value.copy(isPaymentUnverifiedHold = hold, isSubmittingSale = !hold)
            val before = flow.value
            assertFalse(h.vm.saveCurrentBasketAsDraft())
            assertTrue(runBlocking { h.vm.resumeSaleDraftAsync(id).isFailure })
            assertEquals(before, flow.value)
        }
    }

    @Test fun productionResumeDoesNotSilentlyReduceOrDropSavedStockLines() {
        for (available in listOf("1", "0")) {
            val h = harness()
            val product = seed(h, "2", isTracked = true, stock = "10")
            assertTrue(h.vm.saveCurrentBasketAsDraft())
            val draft = h.vm.uiState.value.savedDrafts.first()
            h.serverItems[product.id] = toCatalogItem(product.copy(stockCountExact = BigDecimal(available)))
            val flow = state(h.vm)
            flow.value = flow.value.copy(basket = emptyList())
            val savedDrafts = flow.value.savedDrafts
            assertTrue("Changed stock must fail closed", runBlocking { h.vm.resumeSaleDraftAsync(draft.id).isFailure })
            assertEquals(savedDrafts, flow.value.savedDrafts)
            assertTrue(flow.value.basket.isEmpty())
        }
    }

    @Test fun productionResumeWithSufficientStockPreservesSavedPriceTaxAndQuantity() {
        val h = harness()
        val product = seed(h, "2", isTracked = true, stock = "10")
        val original = h.vm.uiState.value.basket.single()
        assertTrue(h.vm.saveCurrentBasketAsDraft())
        val draft = h.vm.uiState.value.savedDrafts.first()
        h.serverItems[product.id] = toCatalogItem(product.copy(
            priceExact = BigDecimal("99.99"),
            stockCountExact = BigDecimal("3")
        ))
        h.vm.clearBasket()
        assertTrue(runBlocking { h.vm.resumeSaleDraftAsync(draft.id).isSuccess })
        val restored = h.vm.uiState.value.basket.single()
        assertEquals(original.lineId, restored.lineId)
        assertEquals(original.quantity, restored.quantity)
        assertEquals(original.unitPriceExact, restored.unitPriceExact)
        assertEquals(original.taxRateExact, restored.taxRateExact)
        assertEquals(original.taxRateId, restored.taxRateId)
    }
}
