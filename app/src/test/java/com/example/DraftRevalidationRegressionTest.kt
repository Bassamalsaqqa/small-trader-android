package com.example

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import com.example.data.CurrentAuthScope
import com.example.data.OfflineDemoTraderRepository
import com.example.data.ProductionTraderRepository
import com.example.data.TraderRepository
import com.example.data.mobile.client.MobileMerchantApiClient
import com.example.data.mobile.contract.ClientUuid
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.contract.TaxPercentage
import com.example.data.mobile.readclient.BootstrapTax
import com.example.data.mobile.readclient.http.OkHttpTransport
import com.example.model.AppLanguage
import com.example.model.BasketItem
import com.example.model.Customer
import com.example.model.DiscountPreset
import com.example.model.InvoiceRecord
import com.example.model.Product
import com.example.model.ProductCategory
import com.example.model.SaleDraft
import com.example.model.TraderScreen
import com.example.model.UserRole
import com.example.model.UserSession
import com.example.ui.screens.CashPaymentScreen
import com.example.ui.screens.InvoiceReviewScreen
import com.example.ui.screens.NewSaleScreen
import com.example.ui.theme.SmallTraderTheme
import com.example.viewmodel.TraderUiState
import com.example.viewmodel.TraderViewModel
import java.math.BigDecimal
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import android.os.Looper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DraftRevalidationRegressionTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private var server: MockWebServer? = null
    private var baseOrigin: String = ""

    private val companyId = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789A")
    private val actorId = ServerUlid.parse("01JCV8X9M8T1V2W3X4Y5Z67890")
    private val deviceId = ClientUuid.parse("550e8400-e29b-41d4-a716-446655440000")
    private val warehouseId = ServerUlid.parse("01JCV8X9M9A2B3C4D5E6F7G8H9")
    private val otherWarehouseId = ServerUlid.parse("01JCV8X9M9A2B3C4D5E6F7G8H0")
    private val baseUnitId = ServerUlid.parse("01JCV8X9MBV4W5X6Y7Z8012345")
    private val boxUnitId = ServerUlid.parse("01JCV8X9MC6789ABCDEFGHJKMN")
    private val validToken = "1|sanctum_valid_token_draft_revalidation_123456"

    @Before
    fun setUp() {
        val s = MockWebServer()
        s.start()
        baseOrigin = "http://127.0.0.1:${s.port}"
        server = s
    }

    @After
    fun tearDown() {
        server?.shutdown()
        server = null
    }

    private fun validUlidList(count: Int): List<String> {
        val alphabet = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
        return (0 until count).map { idx ->
            val c1 = alphabet[idx / alphabet.length]
            val c2 = alphabet[idx % alphabet.length]
            "01JCV8X9M6A1B2C3D4E5F6${c1}${c2}00"
        }
    }

    private val checkoutGrants = setOf("sales.invoice.create", "sales.invoice.post", "money.receipt.create", "money.receipt.allocate")

    private fun createProdRepo(
        checkout: Boolean = false,
        generationProvider: () -> Long? = { 1L },
        bootstrapTaxes: List<BootstrapTax> = emptyList()
    ): ProductionTraderRepository {
        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val apiClient = MobileMerchantApiClient(transport, baseOrigin) { validToken }
        return ProductionTraderRepository.forTesting(
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            warehouseId = warehouseId,
            bootstrapTaxes = bootstrapTaxes,
            permissions = if (checkout) checkoutGrants else setOf("sales.invoice.create"),
            authScopeProvider = {
                val gen = generationProvider() ?: return@forTesting null
                CurrentAuthScope(
                    companyId = companyId,
                    actorId = actorId,
                    deviceId = deviceId,
                    token = validToken,
                    generation = gen
                )
            }
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun stateFlow(vm: TraderViewModel): MutableStateFlow<TraderUiState> =
        TraderViewModel::class.java.getDeclaredField("_uiState").apply { isAccessible = true }
            .get(vm) as MutableStateFlow<TraderUiState>

    private fun sampleProdProduct(
        id: String,
        unitId: String = baseUnitId.value,
        conversion: BigDecimal = BigDecimal.ONE,
        price: BigDecimal = BigDecimal("10.00"),
        stock: BigDecimal = BigDecimal("25"),
        isTracked: Boolean = true,
        taxRateId: String? = null,
        taxRateExact: BigDecimal? = BigDecimal.ZERO
    ): Product = Product(
        id = id,
        nameAr = "صنف $id",
        nameEn = "Product $id",
        category = ProductCategory.PANTRY,
        barcode = "625$id",
        priceExact = price,
        costExact = null,
        unitAr = if (conversion.compareTo(BigDecimal.ONE) == 0) "قطعة" else "صندوق",
        unitEn = if (conversion.compareTo(BigDecimal.ONE) == 0) "PCS" else "BOX",
        stockCountExact = stock,
        accentHex = 0xFF1D4E89,
        isStockTracked = isTracked,
        warehouseName = "Main Warehouse",
        productUnitId = unitId,
        taxRateId = taxRateId,
        taxRateExact = taxRateExact,
        isTaxInclusive = false,
        conversionToBaseExact = conversion,
        sku = "SKU-${id.takeLast(4)}"
    ).copy(saleCurrencyMinorUnits = 2)

    private fun productJson(
        id: String,
        sku: String = "SKU-${id.takeLast(4)}",
        availableQuantity: String = "25.000000",
        isTracked: Boolean = true,
        boxConversion: String = "6.000000",
        includeBoxUnit: Boolean = true,
        defaultIsPiece: Boolean = true,
        piecePrice: String = "10.000000",
        boxPrice: String = "58.000000"
    ): String {
        val units = buildList {
            add(
                """
                {
                  "product_unit_id": "${baseUnitId.value}",
                  "unit_id": "${baseUnitId.value}",
                  "code": "PCS",
                  "name": "Piece",
                  "conversion_to_base": "1.000000",
                  "is_base": true,
                  "is_default_sale": $defaultIsPiece,
                  "sale_price": "$piecePrice"
                }
                """.trimIndent()
            )
            if (includeBoxUnit) {
                add(
                    """
                    {
                      "product_unit_id": "${boxUnitId.value}",
                      "unit_id": "${boxUnitId.value}",
                      "code": "BOX",
                      "name": "Box",
                      "conversion_to_base": "$boxConversion",
                      "is_base": false,
                      "is_default_sale": ${!defaultIsPiece},
                      "sale_price": "$boxPrice"
                    }
                    """.trimIndent()
                )
            }
        }.joinToString(",")
        val defaultJson = if (defaultIsPiece || !includeBoxUnit) {
            """
            {
              "unit_id": "${baseUnitId.value}",
              "product_unit_id": "${baseUnitId.value}",
              "conversion_to_base": "1.000000",
              "sale_price": "$piecePrice"
            }
            """.trimIndent()
        } else {
            """
            {
              "unit_id": "${boxUnitId.value}",
              "product_unit_id": "${boxUnitId.value}",
              "conversion_to_base": "$boxConversion",
              "sale_price": "$boxPrice"
            }
            """.trimIndent()
        }
        return """
        {
          "id": "$id",
          "sku": "$sku",
          "barcode": null,
          "name": "Fresh $sku",
          "unit_price": "$piecePrice",
          "tax_rate": null,
          "tax_rate_id": null,
          "is_tracked": $isTracked,
          "available_quantity": "$availableQuantity",
          "base_unit": {
            "id": "${baseUnitId.value}",
            "code": "PCS",
            "name": "Piece"
          },
          "default_unit": $defaultJson,
          "units": [$units]
        }
        """.trimIndent()
    }

    private fun lookupEnvelopeJson(requestedIds: List<String>, productsJson: List<String>): String = """
        {
          "company_id": "${companyId.value}",
          "generated_at": "2026-12-01T10:00:00Z",
          "lookup_context": {
            "mode": "exact_ids",
            "schema_version": "1",
            "warehouse_id": "${warehouseId.value}",
            "requested_ids": [${requestedIds.joinToString(",") { "\"$it\"" }}]
          },
          "products": [${productsJson.joinToString(",")}]
        }
    """.trimIndent()

    @Test
    fun resumedLineIncrementUsesItsWarehouseStockInsteadOfTheCatalogPage() {
        val id = validUlidList(1).single()
        for ((catalogStock, lineStock, quantity, expected) in listOf(
            listOf("5", "12", "5", "6"),
            listOf("50", "4", "4", "4")
        )) {
            val vm = TraderViewModel(createProdRepo())
            val line = BasketItem(sampleProdProduct(id, stock = BigDecimal(lineStock)), BigDecimal(quantity))
            val flow = stateFlow(vm)
            flow.value = flow.value.copy(
                products = listOf(sampleProdProduct(id, stock = BigDecimal(catalogStock))),
                basket = listOf(line)
            )
            vm.incrementBasketLine(line.lineId)
            assertEquals(BigDecimal(expected), vm.uiState.value.basket.single().quantity)
        }
    }

    @Test
    fun cancelledResumeCannotUnlockANewResumeOfTheSameDraft() {
        val id = validUlidList(1).single()
        val firstGate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val secondGate = kotlinx.coroutines.CompletableDeferred<Unit>()
        var calls = 0
        val response = com.example.data.mobile.readclient.ProductLookupResponse.fromStrictJson(
            com.example.data.mobile.contract.StrictJsonParser.parseObject(
                lookupEnvelopeJson(listOf(id), listOf(productJson(id)))
            )
        )
        val repo = object : TraderRepository by createProdRepo() {
            override suspend fun lookupProductsByIds(productIds: List<String>, warehouseId: String?): Result<com.example.data.mobile.readclient.ProductLookupBatchResult> {
                val gate = if (++calls == 1) firstGate else secondGate
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { gate.await() }
                return Result.success(com.example.data.mobile.readclient.ProductLookupBatchResult(
                    companyId = response.companyId,
                    warehouseId = response.lookupContext.warehouseId,
                    requestedIds = response.lookupContext.requestedIds,
                    productsById = response.products.associateBy { it.id.value }
                ))
            }
        }
        val vm = TraderViewModel(repo)
        val draft = SaleDraft(
            id = "same_draft", titleAr = "مسودة", titleEn = "Draft", timestamp = "12:30",
            items = listOf(BasketItem(sampleProdProduct(id), BigDecimal.ONE)),
            warehouseId = warehouseId.value, hasExplicitDiscountIntent = true
        )
        val flow = stateFlow(vm)
        flow.value = flow.value.copy(savedDrafts = listOf(draft), basket = emptyList())
        fun drainUntil(done: () -> Boolean) {
            val deadline = System.currentTimeMillis() + 5000
            while (!done() && System.currentTimeMillis() < deadline) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }
            assertTrue(done())
        }
        var firstCompletion: Boolean? = null
        var secondCompletion: Boolean? = null
        try {
            vm.resumeSaleDraft(draft.id) { firstCompletion = it }
            drainUntil { calls == 1 }
            vm.switchUserSession(vm.uiState.value.currentSession)
            vm.resumeSaleDraft(draft.id) { secondCompletion = it }
            drainUntil { calls == 2 }
            val generation = vm.uiState.value.resumingGeneration
            firstGate.complete(Unit)
            drainUntil { firstCompletion != null }
            assertEquals(false, firstCompletion)
            assertTrue(vm.uiState.value.isResumingDraft)
            assertEquals(generation, vm.uiState.value.resumingGeneration)
            var thirdCompletion: Boolean? = null
            vm.resumeSaleDraft(draft.id) { thirdCompletion = it }
            assertEquals(false, thirdCompletion)
            assertEquals(2, calls)
            secondGate.complete(Unit)
            drainUntil { secondCompletion != null }
            assertEquals(true, secondCompletion)
            assertFalse(vm.uiState.value.isResumingDraft)
            assertNull(vm.uiState.value.resumingGeneration)
            assertEquals(1, vm.uiState.value.basket.size)
        } finally {
            firstGate.complete(Unit)
            secondGate.complete(Unit)
        }
    }

    @Test
    fun productionInit_startsWithEmptyDraftsAndNoDemoUsers_andDemoInitSeedsOnlyWhenDemo() {
        val prodVm = TraderViewModel(createProdRepo())
        assertFalse(prodVm.uiState.value.currentSession.isDemoSession)
        assertTrue("Production init must start with empty savedDrafts", prodVm.uiState.value.savedDrafts.isEmpty())
        assertEquals(1, prodVm.uiState.value.availableUsers.size)

        val demoVm = TraderViewModel(OfflineDemoTraderRepository())
        assertTrue(demoVm.uiState.value.currentSession.isDemoSession)
        assertTrue("Explicit demo session seeds demo drafts", demoVm.uiState.value.savedDrafts.isNotEmpty())
        assertTrue(demoVm.uiState.value.availableUsers.size > 1)
    }

    @Test
    fun invalidateForInactiveScope_andDemoToProdSwitch_clearSavedDraftsAndScopeState() {
        var activeGen: Long? = 1L
        val repo = createProdRepo(generationProvider = { activeGen })
        val vm = TraderViewModel(repo)
        val prodId = validUlidList(1).single()
        val flow = stateFlow(vm)
        val p = sampleProdProduct(prodId)
        flow.value = flow.value.copy(
            basket = listOf(BasketItem(p, BigDecimal("2"))),
            customerNote = "VIP note",
            discountPreset = DiscountPreset.PERCENT_5,
            customDiscountText = "2"
        )
        assertTrue(vm.saveCurrentBasketAsDraft("To Clear"))
        assertEquals(1, vm.uiState.value.savedDrafts.size)

        activeGen = null
        vm.navigateTo(TraderScreen.NEW_SALE)
        val cleared = vm.uiState.value
        assertTrue(cleared.isScopeInvalidated)
        assertTrue(cleared.savedDrafts.isEmpty())
        assertTrue(cleared.basket.isEmpty())
        assertFalse(cleared.isResumingDraft)
        assertNull(cleared.resumingDraftId)
        assertEquals("", cleared.customerNote)
        assertEquals(DiscountPreset.NONE, cleared.discountPreset)
        assertTrue(cleared.saleTaxOptions.isEmpty())

        val demoVm = TraderViewModel(OfflineDemoTraderRepository())
        assertTrue(demoVm.uiState.value.savedDrafts.isNotEmpty())
        demoVm.switchUserSession(
            UserSession(
                id = actorId.value,
                name = "Prod",
                username = "prod",
                role = UserRole.OWNER,
                branchNameAr = "الفرع",
                branchNameEn = "Branch",
                isDemoSession = false,
                permissions = setOf("pos.sale")
            )
        )
        assertTrue("Switching demo -> production must clear demo drafts", demoVm.uiState.value.savedDrafts.isEmpty())
    }

    @Test
    fun saveAndResume_requireExplicitAuthoritativeWarehouse_andRefuseMissingOrMismatched() = runBlocking {
        // Missing warehouse fails closed on save
        val demo = OfflineDemoTraderRepository()
        val noWhRepo = object : TraderRepository by demo {
            override fun getCurrentSession() = demo.getCurrentSession().copy(isDemoSession = false)
            override fun activeWarehouseId(): String? = null
        }
        val noWhVm = TraderViewModel(noWhRepo)
        val flowNoWh = stateFlow(noWhVm)
        flowNoWh.value = flowNoWh.value.copy(
            basket = listOf(BasketItem(sampleProdProduct(validUlidList(1).single()), BigDecimal.ONE))
        )
        assertFalse(noWhVm.saveCurrentBasketAsDraft())
        assertTrue(noWhVm.uiState.value.savedDrafts.isEmpty())
        assertTrue(noWhVm.uiState.value.isBannerError)
        assertNotNull(noWhVm.uiState.value.lastScannedBannerEn)

        // Valid warehouse stamps warehouseId; missing/mismatched warehouseId refuses resume with zero HTTP requests
        val vm = TraderViewModel(createProdRepo())
        val prodId = validUlidList(1).single()
        val flow = stateFlow(vm)
        val p = sampleProdProduct(prodId)
        flow.value = flow.value.copy(basket = listOf(BasketItem(p, BigDecimal.ONE)))
        assertTrue(vm.saveCurrentBasketAsDraft("Stamped"))
        val stamped = vm.uiState.value.savedDrafts.single()
        assertEquals(warehouseId.value, stamped.warehouseId)

        val missingWhDraft = stamped.copy(id = "missing_wh", warehouseId = null)
        val wrongWhDraft = stamped.copy(id = "wrong_wh", warehouseId = otherWarehouseId.value)
        val activeLine = BasketItem(p, BigDecimal("4"))
        flow.value = flow.value.copy(
            savedDrafts = listOf(missingWhDraft, wrongWhDraft),
            basket = listOf(activeLine)
        )

        assertTrue(vm.resumeSaleDraftAsync(missingWhDraft.id).isFailure)
        assertEquals(listOf(activeLine), vm.uiState.value.basket)
        assertEquals(listOf(missingWhDraft, wrongWhDraft), vm.uiState.value.savedDrafts)

        assertTrue(vm.resumeSaleDraftAsync(wrongWhDraft.id).isFailure)
        assertEquals(listOf(activeLine), vm.uiState.value.basket)
        assertEquals(listOf(missingWhDraft, wrongWhDraft), vm.uiState.value.savedDrafts)
        assertEquals(0, server!!.requestCount)
    }

    @Test
    fun productionRejectsUnpricedCatalogAddsScansAndLegacyDraftsButKeepsExplicitZero() = runBlocking {
        val productId = validUlidList(1).single()
        val vm = TraderViewModel(createProdRepo())
        val flow = stateFlow(vm)
        val unpriced = sampleProdProduct(productId).copy(priceExact = null)
        flow.value = flow.value.copy(products = listOf(unpriced))
        vm.addProductToBasket(unpriced, 1)
        assertTrue(vm.uiState.value.basket.isEmpty())
        assertTrue(vm.uiState.value.isBannerError)
        vm.simulateBarcodeScan(unpriced)
        assertTrue(vm.uiState.value.basket.isEmpty())
        assertEquals(0, vm.uiState.value.scanCountSession)

        // Legacy data already containing a synthetic zero must not gain a configured price on resume.
        flow.value = flow.value.copy(basket = listOf(BasketItem(unpriced, 1)))
        assertTrue(vm.saveCurrentBasketAsDraft("Unresolved price"))
        val saved = vm.uiState.value.savedDrafts.single()
        vm.clearBasket()
        server!!.enqueue(MockResponse().setResponseCode(200).setBody(lookupEnvelopeJson(
            requestedIds = listOf(productId), productsJson = listOf(productJson(id = productId))
        )))
        assertTrue(vm.resumeSaleDraftAsync(saved.id).isFailure)
        assertTrue(vm.uiState.value.basket.isEmpty())
        assertEquals(listOf(saved), vm.uiState.value.savedDrafts)
        assertEquals(null, saved.items.single().product.priceExact)

        val explicitlyFree = unpriced.copy(priceExact = BigDecimal.ZERO)
        flow.value = flow.value.copy(products = listOf(explicitlyFree))
        vm.addProductToBasket(explicitlyFree, 1)
        assertEquals(1, vm.uiState.value.basket.size)
        assertEquals(BigDecimal.ZERO, vm.uiState.value.basket.single().unitPriceExact)
    }

    @Test
    fun productionResume_offPageProduct_usesFreshLookupWithoutFirst50Fallback_andPreservesSavedUnitAndPrice() = runBlocking {
        val (first50Id, offPageId, customerId) = validUlidList(3)

        fun enqueueOffPageLookup() = server!!.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    lookupEnvelopeJson(
                        requestedIds = listOf(offPageId),
                        productsJson = listOf(
                            productJson(
                                id = offPageId,
                                availableQuantity = "12.000000",
                                boxConversion = "6.000000",
                                includeBoxUnit = true,
                                defaultIsPiece = true, // server default switched back to Piece!
                                piecePrice = "15.000000",
                                boxPrice = "85.000000" // server Box price changed too!
                            )
                        )
                    )
                )
        )

        enqueueOffPageLookup()
        val vm = TraderViewModel(createProdRepo())
        val flow = stateFlow(vm)
        val first50Product = sampleProdProduct(first50Id, price = BigDecimal("5.00"))
        val savedBoxProduct = sampleProdProduct(
            id = offPageId,
            unitId = boxUnitId.value,
            conversion = BigDecimal("6.000000"),
            price = BigDecimal("58.00"),
            stock = BigDecimal("99")
        )
        val draftLine = BasketItem(
            product = savedBoxProduct,
            quantity = BigDecimal("2"), // 2 * 6 = 12 base
            unitPriceExact = BigDecimal("58.00"),
            taxRateId = null,
            taxRateExact = BigDecimal.ZERO,
            isTaxInclusive = false
        )
        flow.value = flow.value.copy(
            products = listOf(first50Product), // Notice offPageId is NOT in first-50 state.products!
            basket = listOf(draftLine),
            customerNote = "Off-page draft"
        )
        assertTrue(vm.saveCurrentBasketAsDraft("Box off-page"))
        val saved = vm.uiState.value.savedDrafts.single()
        val draftId = saved.id
        vm.clearBasket()

        val result = vm.resumeSaleDraftAsync(draftId)
        assertTrue("Off-page fresh lookup must succeed: ${result.exceptionOrNull()}", result.isSuccess)
        assertEquals(1, server!!.requestCount)
        val reqIdsParam = server!!.takeRequest(1, TimeUnit.SECONDS)!!.requestUrl?.queryParameter("ids") ?: ""
        assertTrue("Expected $offPageId in query ids, got: $reqIdsParam", reqIdsParam.contains(offPageId))

        // state.products first-50 slice untouched
        assertEquals(listOf(first50Product), vm.uiState.value.products)

        val restored = vm.uiState.value.basket.single()
        assertEquals(draftLine.lineId, restored.lineId)
        assertEquals(boxUnitId.value, restored.product.productUnitId)
        assertEquals(0, BigDecimal("6.000000").compareTo(restored.product.conversionToBaseExact))
        assertEquals(0, BigDecimal("58.00").compareTo(restored.unitPriceExact))
        assertEquals(0, BigDecimal("2").compareTo(restored.quantity))
        assertEquals("Off-page draft", vm.uiState.value.customerNote)
        assertNull(vm.uiState.value.selectedCustomerId)
        assertFalse(vm.uiState.value.needsCustomerDecision)

        // A retained party must not silently become a walk-in when the seller lacks directory access.
        val retained = saved.copy(customerId = customerId)
        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val seller = ProductionTraderRepository.forTesting(
            apiClient = MobileMerchantApiClient(transport, baseOrigin) { validToken },
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            warehouseId = warehouseId,
            permissions = checkoutGrants
        )
        try {
            val sellingVm = TraderViewModel(seller)
            val selling = stateFlow(sellingVm)
            assertFalse(selling.value.currentSession.isDemoSession)
            assertEquals(checkoutGrants, selling.value.currentSession.permissions)
            assertFalse(selling.value.currentSession.canReadCustomers())
            selling.value = selling.value.copy(savedDrafts = listOf(retained))
            enqueueOffPageLookup()
            sellingVm.resumeSaleDraftAsync(retained.id).getOrThrow()
            sellingVm.setCashExactAmount()
            val ready = selling.value
            assertEquals(draftLine.lineId, ready.basket.single().lineId)
            assertTrue(ready.isExactCashTendered)
            assertEquals(customerId, ready.selectedCustomerId)
            assertNull(ready.selectedCustomer)
            assertTrue(ready.needsCustomerDecision)
            assertNull(ready.checkoutErrorMessage)

            sellingVm.completeCashSale()
            val blocked = selling.value
            assertEquals(
                "The selected customer is unavailable. Review the customer on the invoice before payment.",
                blocked.checkoutErrorEn
            )
            assertEquals(
                "الزبون المحدّد غير متاح. راجع الزبون في الفاتورة قبل الدفع.",
                blocked.checkoutErrorMessage
            )
            assertEquals(ready.invoices, blocked.invoices)
            assertEquals(ready.basket, blocked.basket)
            assertFalse(blocked.isSubmittingSale)
            assertEquals(customerId, blocked.selectedCustomerId)
            assertTrue(blocked.needsCustomerDecision)

            sellingVm.assignCustomerToSale(null)
            assertNull(selling.value.selectedCustomerId)
            assertFalse(selling.value.needsCustomerDecision)
            assertNull(selling.value.checkoutErrorMessage)
            assertEquals(ready.basket, selling.value.basket)
            assertEquals(2, server!!.requestCount)
        } finally {
            seller.close()
        }
    }

    @Test
    fun productionResume_failClosedOnMissingUnitConversionChangeOrAuthError_retainsActiveBasketAndDraft() = runBlocking {
        val id = validUlidList(2)[0]
        val activeOtherId = validUlidList(2)[1]

        // 4 failure responses: (1) missing product, (2) inactive/removed Box unit, (3) conversion changed 6->12, (4) HTTP 401
        server!!.enqueue(MockResponse().setResponseCode(200).setBody(lookupEnvelopeJson(listOf(id), emptyList())))
        server!!.enqueue(MockResponse().setResponseCode(200).setBody(lookupEnvelopeJson(listOf(id), listOf(productJson(id, includeBoxUnit = false)))))
        server!!.enqueue(MockResponse().setResponseCode(200).setBody(lookupEnvelopeJson(listOf(id), listOf(productJson(id, boxConversion = "12.000000")))))
        server!!.enqueue(MockResponse().setResponseCode(401).setBody("""{"message":"Unauthenticated"}"""))

        val vm = TraderViewModel(createProdRepo())
        val flow = stateFlow(vm)
        val draftProduct = sampleProdProduct(id, unitId = boxUnitId.value, conversion = BigDecimal("6"))
        val draft = SaleDraft(
            id = "d_fail_cases",
            titleAr = "مسودة",
            titleEn = "Draft",
            timestamp = "12:00",
            items = listOf(BasketItem(draftProduct, BigDecimal("1"))),
            warehouseId = warehouseId.value,
            hasExplicitDiscountIntent = true
        )
        val activeLine = BasketItem(sampleProdProduct(activeOtherId), BigDecimal("3"))

        repeat(4) { attempt ->
            flow.value = flow.value.copy(
                savedDrafts = listOf(draft),
                basket = listOf(activeLine),
                customerNote = "Active sale note",
                discountPreset = DiscountPreset.NONE
            )
            val res = vm.resumeSaleDraftAsync(draft.id)
            assertTrue("Attempt $attempt must fail closed", res.isFailure)
            assertEquals("Active basket untouched on failure $attempt", listOf(activeLine), vm.uiState.value.basket)
            assertEquals("Saved drafts untouched on failure $attempt", listOf(draft), vm.uiState.value.savedDrafts)
            assertEquals("Active sale note", vm.uiState.value.customerNote)
            assertFalse(vm.uiState.value.isResumingDraft)
            assertNull(vm.uiState.value.resumingDraftId)
            assertTrue(vm.uiState.value.isBannerError)
            assertNotNull(vm.uiState.value.lastScannedBannerEn)
        }
    }

    @Test
    fun productionResume_aggregatesMultiUnitDemandAndEnforcesChunkBoundsWith1And30And100Products() = runBlocking {
        val id = validUlidList(1).single()
        // Repeated product in same draft: 3 Boxes (conv 6 = 18) + 2 Pieces (conv 1 = 2) => 20 base demand
        // First response has only 19 available -> fails closed; second response has 20 -> succeeds!
        server!!.enqueue(MockResponse().setResponseCode(200).setBody(lookupEnvelopeJson(listOf(id), listOf(productJson(id, availableQuantity = "19.000000")))))
        server!!.enqueue(MockResponse().setResponseCode(200).setBody(lookupEnvelopeJson(listOf(id), listOf(productJson(id, availableQuantity = "20.000000")))))

        val vm = TraderViewModel(createProdRepo())
        val flow = stateFlow(vm)
        val boxLine = BasketItem(sampleProdProduct(id, unitId = boxUnitId.value, conversion = BigDecimal("6"), price = BigDecimal("58.00")), BigDecimal("3"))
        val pieceLine = BasketItem(sampleProdProduct(id, unitId = baseUnitId.value, conversion = BigDecimal("1"), price = BigDecimal("10.00")), BigDecimal("2"))
        val multiUnitDraft = SaleDraft(
            id = "d_multi_unit",
            titleAr = "وحدات متعددة",
            titleEn = "Multi unit",
            timestamp = "12:05",
            items = listOf(boxLine, pieceLine),
            warehouseId = warehouseId.value,
            hasExplicitDiscountIntent = true
        )
        flow.value = flow.value.copy(savedDrafts = listOf(multiUnitDraft), basket = emptyList())

        assertTrue("19 base stock < 20 combined demand must fail", vm.resumeSaleDraftAsync(multiUnitDraft.id).isFailure)
        assertTrue(vm.uiState.value.basket.isEmpty())
        assertEquals(listOf(multiUnitDraft), vm.uiState.value.savedDrafts)

        assertTrue("20 base stock == 20 combined demand must succeed", vm.resumeSaleDraftAsync(multiUnitDraft.id).isSuccess)
        assertEquals(2, vm.uiState.value.basket.size)
        assertEquals(boxLine.lineId, vm.uiState.value.basket[0].lineId)
        assertEquals(pieceLine.lineId, vm.uiState.value.basket[1].lineId)

        // Now measure real chunk counts & elapsed durations for 1, 30, and 100 distinct products
        val all100Ids = validUlidList(100)
        server!!.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val reqIds = request.requestUrl?.queryParameter("ids")
                    ?.split(",")
                    ?.filter { it.isNotBlank() }
                    .orEmpty()
                assertTrue("Chunk must be 1..30 IDs, got ${reqIds.size}", reqIds.size in 1..30)
                return MockResponse()
                    .setResponseCode(200)
                    .setBody(lookupEnvelopeJson(reqIds, reqIds.map { reqId -> productJson(reqId) }))
            }
        }

        val measurements = linkedMapOf<Int, Pair<Int, Long>>()
        for (count in listOf(1, 30, 100)) {
            val reqBefore = server!!.requestCount
            val subIds = all100Ids.take(count)
            val draft = SaleDraft(
                id = "d_perf_$count",
                titleAr = "مسودة $count",
                titleEn = "Draft $count",
                timestamp = "12:10",
                items = subIds.map { pid -> BasketItem(sampleProdProduct(pid), BigDecimal("1")) },
                warehouseId = warehouseId.value,
                hasExplicitDiscountIntent = true
            )
            flow.value = flow.value.copy(savedDrafts = listOf(draft), basket = emptyList())
            val startNs = System.nanoTime()
            val res = vm.resumeSaleDraftAsync(draft.id)
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs)
            assertTrue("Count=$count must succeed: ${res.exceptionOrNull()}", res.isSuccess)
            assertEquals(count, vm.uiState.value.basket.size)
            val chunksUsed = server!!.requestCount - reqBefore
            val expectedChunks = (count + 29) / 30
            assertEquals("Expected $expectedChunks chunks for $count items", expectedChunks, chunksUsed)
            measurements[count] = chunksUsed to elapsedMs
        }
        println("DRAFT_REVALIDATION_METRICS: " + measurements.entries.joinToString { (n, m) ->
            "${n}items=${m.first}chunks/${m.second}ms"
        })
    }

    @Test
    fun productionResume_chunk2Failure_retainsEntire35ItemDraftAndActiveBasket() = runBlocking {
        val ids35 = validUlidList(35)
        var calls = 0
        server!!.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                calls++
                return if (calls == 1) {
                    val reqIds = request.requestUrl?.queryParameter("ids")
                        ?.split(",")
                        ?.filter { it.isNotBlank() }
                        .orEmpty()
                    MockResponse().setResponseCode(200).setBody(lookupEnvelopeJson(reqIds, reqIds.map { productJson(it) }))
                } else {
                    MockResponse().setResponseCode(500).setBody("""{"message":"Chunk 2 failed"}""")
                }
            }
        }

        val vm = TraderViewModel(createProdRepo())
        val flow = stateFlow(vm)
        val draft35 = SaleDraft(
            id = "d_35",
            titleAr = "35 صنف",
            titleEn = "35 items",
            timestamp = "12:20",
            items = ids35.map { BasketItem(sampleProdProduct(it), BigDecimal("1")) },
            warehouseId = warehouseId.value,
            hasExplicitDiscountIntent = true
        )
        val activeLine = BasketItem(sampleProdProduct(ids35.first()), BigDecimal("2"))
        flow.value = flow.value.copy(savedDrafts = listOf(draft35), basket = listOf(activeLine))

        val res = vm.resumeSaleDraftAsync(draft35.id)
        assertTrue(res.isFailure)
        assertEquals(2, calls)
        assertEquals(listOf(activeLine), vm.uiState.value.basket)
        assertEquals(listOf(draft35), vm.uiState.value.savedDrafts)
    }

    @Test
    fun productionResume_doubleTapGuardAndStaleCompletionGuards_preventRaceCorruption() {
        val id = validUlidList(2)[0]
        val extraId = validUlidList(2)[1]

        fun setupSuspendedServer(): Pair<CountDownLatch, CountDownLatch> {
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            server!!.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    entered.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    return MockResponse().setResponseCode(200).setBody(lookupEnvelopeJson(listOf(id), listOf(productJson(id))))
                }
            }
            return entered to release
        }

        // 1. Double-tap guard + UI disabled while in-flight
        val (entered1, release1) = setupSuspendedServer()
        val vm1 = TraderViewModel(createProdRepo())
        val flow1 = stateFlow(vm1)
        val p1 = sampleProdProduct(id)
        val draft1 = SaleDraft(
            id = "d_lock",
            titleAr = "مسودة القفل",
            titleEn = "Lock draft",
            timestamp = "12:30",
            items = listOf(BasketItem(p1, BigDecimal("2"))),
            warehouseId = warehouseId.value,
            hasExplicitDiscountIntent = true
        )
        flow1.value = flow1.value.copy(savedDrafts = listOf(draft1), basket = emptyList())

        var firstCallback: Boolean? = null
        var secondCallback: Boolean? = null
        vm1.resumeSaleDraft(draft1.id) { firstCallback = it }
        assertTrue(vm1.uiState.value.isResumingDraft)
        assertEquals(draft1.id, vm1.uiState.value.resumingDraftId)
        assertTrue(entered1.await(3, TimeUnit.SECONDS))

        // Second tap rejected synchronously without launching a second request
        assertFalse(vm1.resumeSaleDraft(draft1.id) { secondCallback = it })
        assertEquals(false, secondCallback)
        assertEquals(1, server!!.requestCount)

        composeTestRule.setContent {
            val st by vm1.uiState.collectAsState()
            SmallTraderTheme(darkTheme = st.isDarkTheme, isRtl = st.language.isRtl) {
                InvoiceReviewScreen(
                    state = st,
                    onAddMoreItems = {},
                    onIncrementProduct = {},
                    onDecrementProduct = {},
                    onRemoveProduct = {},
                    onSelectDiscountPreset = {},
                    onUpdateCustomDiscount = {},
                    onUpdateCustomerNote = {},
                    onAssignCustomer = {},
                    onProceedToCashPayment = {},
                    onResumeDraft = {},
                    onDeleteDraft = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("resume_draft_${draft1.id}").assertIsNotEnabled()
        composeTestRule.onNodeWithTag("delete_draft_${draft1.id}").assertIsNotEnabled()

        release1.countDown()
        val deadline = System.currentTimeMillis() + 5000L
        while (firstCallback == null && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(15)
        }
        composeTestRule.waitForIdle()
        assertEquals(true, firstCallback)
        assertFalse(vm1.uiState.value.isResumingDraft)
        assertEquals(1, vm1.uiState.value.basket.size)

        // 2. Stale completion refused after basket edit, draft deletion, hold, or scope invalidation
        var staleGen: Long? = 1L
        val mutations = listOf<(TraderViewModel, String) -> Unit>(
            { v, _ -> v.addProductToBasket(sampleProdProduct(extraId), 1) },
            { v, did -> v.deleteSaleDraft(did) },
            { v, _ -> stateFlow(v).value = stateFlow(v).value.copy(isPaymentUnverifiedHold = true) },
            { v, _ ->
                staleGen = null
                v.navigateTo(TraderScreen.NEW_SALE)
            }
        )
        for ((idx, mutate) in mutations.withIndex()) {
            staleGen = 1L
            val (entered, release) = setupSuspendedServer()
            val vm = TraderViewModel(createProdRepo(generationProvider = { staleGen }))
            val fl = stateFlow(vm)
            val d = draft1.copy(id = "d_stale_$idx")
            fl.value = fl.value.copy(savedDrafts = listOf(d), basket = emptyList())
            var cb: Boolean? = null
            vm.resumeSaleDraft(d.id) { cb = it }
            assertTrue(entered.await(3, TimeUnit.SECONDS))

            mutate(vm, d.id)
            val snapshotAfterMutation = vm.uiState.value
            release.countDown()
            val tEnd = System.currentTimeMillis() + 5000L
            while (cb == null && System.currentTimeMillis() < tEnd) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(15)
            }
            assertEquals("Stale mutation $idx must refuse completion", false, cb)
            assertEquals(snapshotAfterMutation.basket, vm.uiState.value.basket)
            assertFalse(vm.uiState.value.isResumingDraft)
        }
    }

    @Test
    fun repeatedProductLines_composeKeysAndLineTargetedActions_isolateByLineId() {
        val taxId = ServerUlid.parse("01JCV8X9MTA1B2C3D4E5F67890")
        val vatTax = BootstrapTax(
            id = taxId,
            code = "VAT16",
            name = "VAT 16%",
            rate = TaxPercentage.fromString("16"),
            calculation = "exclusive",
            isDefault = false
        )
        val prodId = validUlidList(1).single()
        val vm = TraderViewModel(createProdRepo(bootstrapTaxes = listOf(vatTax)))
        val flow = stateFlow(vm)

        val pieceProd = sampleProdProduct(prodId, unitId = baseUnitId.value, conversion = BigDecimal.ONE, price = BigDecimal("10.00"), stock = BigDecimal("20"))
        val boxProd = sampleProdProduct(prodId, unitId = boxUnitId.value, conversion = BigDecimal("6"), price = BigDecimal("58.00"), stock = BigDecimal("20"))
        val lineA = BasketItem(pieceProd, BigDecimal("2"), unitPriceExact = BigDecimal("10.00"))
        val lineB = BasketItem(boxProd, BigDecimal("1"), unitPriceExact = BigDecimal("58.00"))
        assertTrue(lineA.lineId != lineB.lineId)

        flow.value = flow.value.copy(
            products = listOf(pieceProd),
            basket = listOf(lineA, lineB)
        )

        // Adding another Piece merges only into matching Piece lineA, NEVER merges financially different Box lineB
        vm.addProductToBasket(pieceProd, 1)
        assertEquals(2, vm.uiState.value.basket.size)
        assertEquals(BigDecimal("3"), vm.uiState.value.basket.first { it.lineId == lineA.lineId }.quantity)
        assertEquals(BigDecimal("1"), vm.uiState.value.basket.first { it.lineId == lineB.lineId }.quantity)

        // Line-targeted tax update touches ONLY lineA
        vm.selectBasketLineTax(lineA.lineId, taxId.value)
        assertEquals(taxId.value, vm.uiState.value.basket.first { it.lineId == lineA.lineId }.taxRateId)
        assertNull(vm.uiState.value.basket.first { it.lineId == lineB.lineId }.taxRateId)

        // InvoiceReviewScreen with repeated product lines renders uniquely and routes buttons by lineId
        composeTestRule.setContent {
            val st by vm.uiState.collectAsState()
            SmallTraderTheme(darkTheme = st.isDarkTheme, isRtl = st.language.isRtl) {
                InvoiceReviewScreen(
                    state = st,
                    onAddMoreItems = {},
                    onIncrementProduct = { vm.addProductToBasket(it, 1) },
                    onDecrementProduct = vm::decrementProductInBasket,
                    onRemoveProduct = vm::removeProductFromBasket,
                    onSelectDiscountPreset = vm::selectDiscountPreset,
                    onUpdateCustomDiscount = vm::updateCustomDiscountText,
                    onUpdateCustomerNote = vm::updateCustomerNote,
                    onAssignCustomer = vm::assignCustomerToSale,
                    onProceedToCashPayment = {},
                    onSelectLineTax = vm::selectSaleLineTax,
                    onIncrementLine = vm::incrementBasketLine,
                    onDecrementLine = vm::decrementBasketLine,
                    onRemoveLine = vm::removeBasketLine,
                    onSelectBasketLineTax = vm::selectBasketLineTax
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("invoice_line_${lineA.lineId}"))
        composeTestRule.onNodeWithTag("invoice_line_${lineA.lineId}").assertIsDisplayed()
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("invoice_line_${lineB.lineId}"))
        composeTestRule.onNodeWithTag("invoice_line_${lineB.lineId}").assertIsDisplayed()

        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("inc_line_${lineB.lineId}"))
        composeTestRule.onNodeWithTag("inc_line_${lineB.lineId}")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        composeTestRule.waitForIdle()
        assertEquals(BigDecimal("3"), vm.uiState.value.basket.first { it.lineId == lineA.lineId }.quantity)
        assertEquals(BigDecimal("2"), vm.uiState.value.basket.first { it.lineId == lineB.lineId }.quantity)

        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("remove_line_${lineA.lineId}"))
        composeTestRule.onNodeWithTag("remove_line_${lineA.lineId}")
            .assertIsDisplayed()
            .performClick()
        composeTestRule.waitForIdle()
        assertEquals(listOf(lineB.lineId), vm.uiState.value.basket.map { it.lineId })
    }

    @Test
    fun newSaleScreen_repeatedProductLines_composeDrawerDoesNotCrashAndTargetsByLineId() {
        val prodId = validUlidList(1).single()
        val vm = TraderViewModel(createProdRepo())
        val flow = stateFlow(vm)
        val p1 = sampleProdProduct(prodId, unitId = baseUnitId.value, conversion = BigDecimal.ONE, price = BigDecimal("10.00"), stock = BigDecimal("20"))
        val p2 = sampleProdProduct(prodId, unitId = boxUnitId.value, conversion = BigDecimal("6"), price = BigDecimal("58.00"), stock = BigDecimal("20"))
        val lineA = BasketItem(p1, BigDecimal("2"), unitPriceExact = BigDecimal("10.00"))
        val lineB = BasketItem(p2, BigDecimal("1"), unitPriceExact = BigDecimal("58.00"))
        flow.value = flow.value.copy(products = listOf(p1), basket = listOf(lineA, lineB))

        composeTestRule.setContent {
            val st by vm.uiState.collectAsState()
            SmallTraderTheme(darkTheme = st.isDarkTheme, isRtl = st.language.isRtl) {
                NewSaleScreen(
                    state = st,
                    onSearchQueryChange = {},
                    onSelectCategory = {},
                    onAddProduct = { vm.addProductToBasket(it, 1) },
                    onDecrementProduct = vm::decrementProductInBasket,
                    onRemoveProduct = vm::removeProductFromBasket,
                    onClearBasket = vm::clearBasket,
                    onOpenScanner = {},
                    onOpenCustomItem = {},
                    onProceedToInvoiceReview = {},
                    onIncrementLine = vm::incrementBasketLine,
                    onDecrementLine = vm::decrementBasketLine,
                    onRemoveLine = vm::removeBasketLine
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("toggle_basket_drawer_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("basket_inc_${lineA.lineId}").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        assertEquals(BigDecimal("3"), vm.uiState.value.basket.first { it.lineId == lineA.lineId }.quantity)
        assertEquals(BigDecimal("1"), vm.uiState.value.basket.first { it.lineId == lineB.lineId }.quantity)
    }

    @Test
    fun insufficientStockDraft_directOpenUsesSingleLookupPreservesDraftThroughCancelHoldFailureAndBlocksNavigationAndPosting() {
        val ids = validUlidList(3)
        val lowId = ids[0]
        val zeroId = ids[1]
        val okId = ids[2]

        server!!.enqueue(
            MockResponse().setResponseCode(200).setBody(
                lookupEnvelopeJson(
                    requestedIds = listOf(lowId, zeroId, okId),
                    productsJson = listOf(
                        productJson(lowId, availableQuantity = "2.000000", includeBoxUnit = false),
                        productJson(zeroId, availableQuantity = "0.000000", includeBoxUnit = false),
                        productJson(okId, availableQuantity = "10.000000", includeBoxUnit = false)
                    )
                )
            )
        )

        val vm = TraderViewModel(createProdRepo(checkout = true))
        vm.setLanguage(AppLanguage.EN)
        val flow = stateFlow(vm)
        val pLow = sampleProdProduct(lowId, price = BigDecimal("12.00"), stock = BigDecimal("10"))
        val pZero = sampleProdProduct(zeroId, price = BigDecimal("8.00"), stock = BigDecimal("10"))
        val pOk = sampleProdProduct(okId, price = BigDecimal("5.00"), stock = BigDecimal("10"))
        val lineLow = BasketItem(pLow, BigDecimal("4"), unitPriceExact = BigDecimal("12.00"))
        val lineZero = BasketItem(pZero, BigDecimal("1"), unitPriceExact = BigDecimal("8.00"))
        val lineOk = BasketItem(pOk, BigDecimal("1"), unitPriceExact = BigDecimal("5.00"))

        val prodCustomer = Customer(
            id = "01JCV8X9MCUST0000000000001",
            nameAr = "زبون اختبار",
            nameEn = "Test Customer",
            balanceExact = BigDecimal.ZERO,
            creditLimitExact = BigDecimal("1000.00"),
            isDetailLoaded = true
        )
        flow.value = flow.value.copy(
            products = listOf(pLow, pZero, pOk),
            customers = listOf(prodCustomer),
            basket = listOf(lineLow, lineZero, lineOk),
            customerNote = "Keep exact note"
        )
        assertTrue(vm.saveCurrentBasketAsDraft("Low stock order"))
        val draft = vm.uiState.value.savedDrafts.single()
        assertTrue(vm.uiState.value.basket.isEmpty())

        composeTestRule.setContent {
            val st by vm.uiState.collectAsState()
            SmallTraderTheme(darkTheme = st.isDarkTheme, isRtl = st.language.isRtl) {
                InvoiceReviewScreen(
                    state = st,
                    onAddMoreItems = {},
                    onIncrementProduct = { vm.addProductToBasket(it, 1) },
                    onDecrementProduct = vm::decrementProductInBasket,
                    onRemoveProduct = vm::removeProductFromBasket,
                    onSelectDiscountPreset = vm::selectDiscountPreset,
                    onUpdateCustomDiscount = vm::updateCustomDiscountText,
                    onUpdateCustomerNote = vm::updateCustomerNote,
                    onAssignCustomer = vm::assignCustomerToSale,
                    onProceedToCashPayment = { vm.navigateTo(TraderScreen.CASH_PAYMENT) },
                    onSaveDraft = { vm.saveCurrentBasketAsDraft() },
                    onResumeDraft = { id -> vm.resumeSaleDraft(id, allowInsufficientStock = true) {} },
                    onDeleteDraft = vm::deleteSaleDraft,
                    onIncrementLine = vm::incrementBasketLine,
                    onDecrementLine = vm::decrementBasketLine,
                    onRemoveLine = vm::removeBasketLine,
                    onCancelDraftRecovery = vm::clearBasket,
                    onUpdateLineQuantity = { lineId, qty -> vm.updateBasketLineQuantity(lineId, qty) }
                )
            }
        }
        composeTestRule.waitForIdle()

        fun drainResume() {
            val deadline = System.currentTimeMillis() + 5000
            while (vm.uiState.value.isResumingDraft && System.currentTimeMillis() < deadline) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }
            composeTestRule.waitForIdle()
        }

        // Single direct tap performs ONE lookup, loads exact saved lines, and keeps original draft recoverable
        composeTestRule.onNodeWithTag("resume_draft_${draft.id}").performScrollTo().performClick()
        drainResume()
        assertEquals(1, server!!.requestCount)
        assertEquals(draft.id, vm.uiState.value.activeRecoveryDraftId)
        assertEquals(listOf(draft), vm.uiState.value.savedDrafts)
        assertEquals(3, vm.uiState.value.basket.size)
        assertEquals(BigDecimal("4"), vm.uiState.value.basket.first { it.lineId == lineLow.lineId }.quantity)
        assertEquals(BigDecimal("1"), vm.uiState.value.basket.first { it.lineId == lineZero.lineId }.quantity)
        assertEquals("Keep exact note", vm.uiState.value.customerNote)
        assertTrue(vm.uiState.value.hasInsufficientBasketStock)

        // Navigation to CASH_PAYMENT is blocked while shortage persists
        vm.navigateTo(TraderScreen.INVOICE_REVIEW)
        vm.navigateTo(TraderScreen.CASH_PAYMENT)
        assertEquals(TraderScreen.INVOICE_REVIEW, vm.uiState.value.currentScreen)

        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("line_stock_shortage_${lineLow.lineId}"))
        composeTestRule.onNodeWithTag("line_stock_shortage_${lineLow.lineId}").assertIsDisplayed()
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("line_stock_shortage_${lineZero.lineId}"))
        composeTestRule.onNodeWithTag("line_stock_shortage_${lineZero.lineId}").assertIsDisplayed()
        composeTestRule.onNodeWithTag("dock_insufficient_stock_warning").assertIsDisplayed()
        composeTestRule.onNodeWithTag("proceed_to_cash_payment_button").assertIsNotEnabled()
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("inc_line_${lineLow.lineId}"))
        composeTestRule.onNodeWithTag("inc_line_${lineLow.lineId}").assertIsNotEnabled()

        // All sale entrypoints (cash, credit, offline) refuse with zero writes while shortage persists
        vm.updateCashInputText("100.00")
        val invoicesBefore = vm.uiState.value.invoices
        vm.completeCashSale(asCreditDebt = false)
        assertEquals(invoicesBefore, vm.uiState.value.invoices)
        assertEquals(listOf(draft), vm.uiState.value.savedDrafts)
        assertTrue(vm.uiState.value.checkoutErrorEn.orEmpty().contains("Insufficient stock"))

        vm.assignCustomerToSale(prodCustomer)
        vm.completeCashSale(asCreditDebt = true)
        assertEquals(invoicesBefore, vm.uiState.value.invoices)
        assertEquals(listOf(draft), vm.uiState.value.savedDrafts)
        assertTrue(vm.uiState.value.checkoutErrorEn.orEmpty().contains("Insufficient stock"))

        vm.setOfflineSalesCapabilityEnabled(true)
        vm.setNetworkOffline(true)
        vm.completeCashSale(asCreditDebt = false)
        assertEquals(invoicesBefore, vm.uiState.value.invoices)
        assertEquals(listOf(draft), vm.uiState.value.savedDrafts)
        assertTrue(vm.uiState.value.checkoutErrorEn.orEmpty().contains("Insufficient stock"))
        vm.setNetworkOffline(false)
        vm.setOfflineSalesCapabilityEnabled(false)

        // Cancel recovery restores empty basket while preserving original draft intact
        composeTestRule.onNodeWithTag("cancel_draft_recovery_button").performClick()
        composeTestRule.waitForIdle()
        assertTrue(vm.uiState.value.basket.isEmpty())
        assertNull(vm.uiState.value.activeRecoveryDraftId)
        assertFalse(vm.uiState.value.isRecoveryStockCheckActive)
        assertEquals(listOf(draft), vm.uiState.value.savedDrafts)

        // Re-open (1 more lookup), reduce 4 -> 2, remove zero-stock line -> navigation & checkout unblock
        server!!.enqueue(
            MockResponse().setResponseCode(200).setBody(
                lookupEnvelopeJson(
                    requestedIds = listOf(lowId, zeroId, okId),
                    productsJson = listOf(
                        productJson(lowId, availableQuantity = "2.000000", includeBoxUnit = false),
                        productJson(zeroId, availableQuantity = "0.000000", includeBoxUnit = false),
                        productJson(okId, availableQuantity = "10.000000", includeBoxUnit = false)
                    )
                )
            )
        )
        composeTestRule.onNodeWithTag("resume_draft_${draft.id}").performScrollTo().performClick()
        drainResume()
        assertEquals(2, server!!.requestCount)

        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("dec_line_${lineLow.lineId}"))
        composeTestRule.onNodeWithTag("dec_line_${lineLow.lineId}").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("dec_line_${lineLow.lineId}").performClick()
        composeTestRule.waitForIdle()
        assertEquals(BigDecimal("2"), vm.uiState.value.basket.first { it.lineId == lineLow.lineId }.quantity)
        composeTestRule.onNodeWithTag("proceed_to_cash_payment_button").assertIsNotEnabled()

        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("remove_line_${lineZero.lineId}"))
        composeTestRule.onNodeWithTag("remove_line_${lineZero.lineId}").performClick()
        composeTestRule.waitForIdle()
        assertFalse(vm.uiState.value.hasInsufficientBasketStock)
        assertEquals(listOf(lineLow.lineId, lineOk.lineId), vm.uiState.value.basket.map { it.lineId })
        composeTestRule.onNodeWithTag("proceed_to_cash_payment_button").assertIsEnabled()

        // Unverified hold or failed post after unblocking still preserves original draft in savedDrafts
        flow.value = flow.value.copy(isPaymentUnverifiedHold = true)
        assertTrue(vm.uiState.value.savedDrafts.any { it.id == draft.id })
        flow.value = flow.value.copy(isPaymentUnverifiedHold = false)
        vm.navigateTo(TraderScreen.CASH_PAYMENT)
        assertEquals(TraderScreen.CASH_PAYMENT, vm.uiState.value.currentScreen)
        // Attempting cash sale against failing server fails cleanly and preserves original draft
        server!!.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(500).setBody("""{"message":"Server error"}""")
        }
        vm.updateCashInputText("100.00")
        vm.completeCashSale(asCreditDebt = false)
        val postDeadline = System.currentTimeMillis() + 5000
        while (vm.uiState.value.isSubmittingSale && System.currentTimeMillis() < postDeadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertFalse(vm.uiState.value.isSubmittingSale)
        assertTrue(vm.uiState.value.savedDrafts.any { it.id == draft.id })
    }

    @Test
    fun removingOrDecrementingLastLine_detachesRecoverySoUnrelatedSalePreservesOriginalDraft_andSaveEditsUpdatesSameDraft() {
        val demoRepo = OfflineDemoTraderRepository()
        val demoVm = TraderViewModel(demoRepo)
        demoVm.setLanguage(AppLanguage.EN)
        val demoProducts = demoVm.uiState.value.products.filter { it.isStockTracked && it.stockCountExact >= BigDecimal("3") }
        val targetProd = demoProducts[0]
        val unrelatedProd = demoProducts[1]

        // Create low-stock draft with single line (qty 3, then drop live demo stock to 1 in repository)
        demoVm.addProductToBasket(targetProd, 3)
        assertTrue(demoVm.saveCurrentBasketAsDraft("Single line low stock"))
        val originalDraft = demoVm.uiState.value.savedDrafts.first()
        runBlocking {
            assertTrue(
                demoRepo.adjustProductStock(
                    productId = targetProd.id,
                    adjustment = -(targetProd.stockCount - 1),
                    reason = "Simulate shortage",
                    operator = demoVm.uiState.value.currentSession
                ).isSuccess
            )
        }
        demoVm.syncFromRepository()
        assertEquals(BigDecimal.ONE, demoVm.uiState.value.products.first { it.id == targetProd.id }.stockCountExact)

        // 1. Open recovery, remove last line via removeBasketLine -> detaches recovery -> unrelated sale preserves original draft
        assertTrue(demoVm.resumeSaleDraft(originalDraft.id, allowInsufficientStock = true) {})
        assertEquals(originalDraft.id, demoVm.uiState.value.activeRecoveryDraftId)
        val onlyLineId = demoVm.uiState.value.basket.single().lineId
        demoVm.removeBasketLine(onlyLineId)
        assertTrue(demoVm.uiState.value.basket.isEmpty())
        assertNull(demoVm.uiState.value.activeRecoveryDraftId)
        assertFalse(demoVm.uiState.value.isRecoveryStockCheckActive)

        demoVm.addProductToBasket(unrelatedProd, 1)
        demoVm.updateCashInputText("500.00")
        demoVm.completeCashSale(asCreditDebt = false)
        assertTrue(
            "Unrelated sale after removing last line must NOT delete original draft",
            demoVm.uiState.value.savedDrafts.any { it.id == originalDraft.id }
        )

        // 2. Open recovery, decrement last line to 0 via decrementBasketLine & decrementProductInBasket -> detaches recovery
        assertTrue(demoVm.resumeSaleDraft(originalDraft.id, allowInsufficientStock = true) {})
        val lineId2 = demoVm.uiState.value.basket.single().lineId
        demoVm.decrementBasketLine(lineId2)
        demoVm.decrementBasketLine(lineId2)
        assertEquals(BigDecimal.ONE, demoVm.uiState.value.basket.single().quantity)
        demoVm.decrementBasketLine(lineId2) // removes last line
        assertTrue(demoVm.uiState.value.basket.isEmpty())
        assertNull(demoVm.uiState.value.activeRecoveryDraftId)
        assertFalse(demoVm.uiState.value.isRecoveryStockCheckActive)

        demoVm.addProductToBasket(unrelatedProd, 1)
        demoVm.updateCashInputText("500.00")
        demoVm.completeCashSale(asCreditDebt = false)
        assertTrue(
            "Unrelated sale after decrementing last line must NOT delete original draft",
            demoVm.uiState.value.savedDrafts.any { it.id == originalDraft.id }
        )

        // Also verify removeProductFromBasket detaches recovery when emptying basket
        assertTrue(demoVm.resumeSaleDraft(originalDraft.id, allowInsufficientStock = true) {})
        demoVm.removeProductFromBasket(targetProd.id)
        assertTrue(demoVm.uiState.value.basket.isEmpty())
        assertNull(demoVm.uiState.value.activeRecoveryDraftId)
        assertFalse(demoVm.uiState.value.isRecoveryStockCheckActive)

        // 3. Explicit save edits updates SAME draft in-place without creating duplicate
        val draftsBeforeEdit = demoVm.uiState.value.savedDrafts.size
        assertTrue(demoVm.resumeSaleDraft(originalDraft.id, allowInsufficientStock = true) {})
        val lineId3 = demoVm.uiState.value.basket.single().lineId
        assertTrue(demoVm.updateBasketLineQuantity(lineId3, BigDecimal.ONE))
        assertFalse(demoVm.uiState.value.hasInsufficientBasketStock)
        assertTrue(demoVm.saveCurrentBasketAsDraft())

        assertEquals(draftsBeforeEdit, demoVm.uiState.value.savedDrafts.size)
        assertEquals(1, demoVm.uiState.value.savedDrafts.count { it.id == originalDraft.id })
        val updatedDraft = demoVm.uiState.value.savedDrafts.first { it.id == originalDraft.id }
        assertEquals(BigDecimal.ONE, updatedDraft.items.single().quantity)
        assertNull(demoVm.uiState.value.activeRecoveryDraftId)
        assertFalse(demoVm.uiState.value.isRecoveryStockCheckActive)
    }

    @Test
    fun preventSelfResumeAndCancelDuringResume_andScopeShortageGatesWithFreshValidityAndLiveDemoStock() {
        val ids = validUlidList(2)
        val prodId = ids[0]
        val otherId = ids[1]

        // 1. Stale/unknown cached stock AND stale retained warehouseAvailabilityByProduct on an ORDINARY sale
        //    (when NOT in recovery) must NEVER block checkout.
        val vm = TraderViewModel(createProdRepo(checkout = true))
        vm.setLanguage(AppLanguage.EN)
        val flow = stateFlow(vm)
        val staleCachedLine = BasketItem(
            sampleProdProduct(prodId, price = BigDecimal("10.00"), stock = BigDecimal("1")),
            BigDecimal("3")
        )
        val otherDraft = SaleDraft(
            id = "d_replace",
            titleAr = "مسودة بديلة",
            titleEn = "Replacement Draft",
            timestamp = "12:00",
            items = listOf(BasketItem(sampleProdProduct(otherId, stock = BigDecimal("5")), BigDecimal("2"))),
            warehouseId = warehouseId.value,
            hasExplicitDiscountIntent = true
        )
        val authScope = vm.uiState.value.activeWarehouseScope
        flow.value = flow.value.copy(
            basket = listOf(staleCachedLine),
            savedDrafts = listOf(otherDraft),
            warehouseAvailabilityScope = authScope,
            warehouseAvailabilityByProduct = mapOf(
                prodId to com.example.viewmodel.ScopedProductAvailability(true, BigDecimal("1"))
            ),
            cashInputText = "50.00"
        )
        assertFalse(vm.uiState.value.isDraftRecoveryActive)
        assertFalse(vm.uiState.value.hasInsufficientBasketStock)

        val showCashScreen = kotlinx.coroutines.flow.MutableStateFlow(false)
        composeTestRule.setContent {
            val st by vm.uiState.collectAsState()
            val showCash by showCashScreen.collectAsState()
            SmallTraderTheme(darkTheme = st.isDarkTheme, isRtl = st.language.isRtl) {
                if (showCash) {
                    CashPaymentScreen(
                        state = st,
                        onSetExactAmount = vm::setCashExactAmount,
                        onSelectDenomination = vm::setCashQuickDenomination,
                        onCompleteSale = { vm.completeCashSale(false) },
                        onCompleteCreditSale = { vm.completeCashSale(true) }
                    )
                } else {
                    InvoiceReviewScreen(
                        state = st,
                        onAddMoreItems = {},
                        onIncrementProduct = {},
                        onDecrementProduct = {},
                        onRemoveProduct = {},
                        onSelectDiscountPreset = {},
                        onUpdateCustomDiscount = {},
                        onUpdateCustomerNote = {},
                        onAssignCustomer = {},
                        onProceedToCashPayment = { vm.navigateTo(TraderScreen.CASH_PAYMENT) },
                        onResumeDraft = { id -> vm.resumeSaleDraft(id, allowInsufficientStock = true) {} },
                        onDeleteDraft = vm::deleteSaleDraft,
                        onCancelDraftRecovery = vm::clearBasket
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("proceed_to_cash_payment_button").assertIsEnabled()

        showCashScreen.value = true
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("complete_sale_button").assertIsEnabled()
        showCashScreen.value = false
        composeTestRule.waitForIdle()

        // 2. Non-empty basket prompts replacement confirmation; cancelling keeps basket & draft untouched with 0 HTTP calls
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("toggle_saved_drafts_button"))
        composeTestRule.onNodeWithTag("toggle_saved_drafts_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("resume_draft_${otherDraft.id}"))
        composeTestRule.onNodeWithTag("resume_draft_${otherDraft.id}").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("confirm_replace_basket_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("cancel_replace_basket_button").performClick()
        composeTestRule.waitForIdle()
        assertEquals(listOf(staleCachedLine), vm.uiState.value.basket)
        assertEquals(listOf(otherDraft), vm.uiState.value.savedDrafts)
        assertEquals(0, server!!.requestCount)

        // 3. During recovery: self-resume is disabled in UI & refused in VM; cancel is disabled while another resume is in flight
        val recDraft = SaleDraft(
            id = "d_self_guard",
            titleAr = "مسودة قيد التعديل",
            titleEn = "Active Recovery Draft",
            timestamp = "12:01",
            items = listOf(BasketItem(sampleProdProduct(prodId, stock = BigDecimal("5")), BigDecimal("4"))),
            warehouseId = warehouseId.value,
            hasExplicitDiscountIntent = true
        )
        flow.value = flow.value.copy(
            savedDrafts = listOf(recDraft, otherDraft),
            basket = listOf(BasketItem(sampleProdProduct(prodId, stock = BigDecimal("1")), BigDecimal("4"))),
            activeRecoveryDraftId = recDraft.id,
            isRecoveryStockCheckActive = true,
            warehouseAvailabilityScope = authScope,
            warehouseAvailabilityByProduct = mapOf(
                prodId to com.example.viewmodel.ScopedProductAvailability(true, BigDecimal("1"))
            )
        )
        composeTestRule.waitForIdle()
        // Self-resume prevented in UI and VM
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("resume_draft_${recDraft.id}"))
        composeTestRule.onNodeWithTag("resume_draft_${recDraft.id}").assertIsNotEnabled()
        assertFalse(vm.resumeSaleDraft(recDraft.id, allowInsufficientStock = true) {})
        assertEquals(0, server!!.requestCount)

        // Warehouse/session mismatch during recovery blocks navigation, dock button, CashPayment buttons, and posting
        val mismatchedScope = authScope!!.copy(warehouseId = otherWarehouseId.value)
        flow.value = flow.value.copy(warehouseAvailabilityScope = mismatchedScope)
        composeTestRule.waitForIdle()
        assertTrue(vm.uiState.value.hasRecoveryScopeMismatch)
        composeTestRule.onNodeWithTag("recovery_scope_mismatch_warning").assertIsDisplayed()
        composeTestRule.onNodeWithTag("proceed_to_cash_payment_button").assertIsNotEnabled()
        vm.navigateTo(TraderScreen.INVOICE_REVIEW)
        vm.navigateTo(TraderScreen.CASH_PAYMENT)
        assertEquals(TraderScreen.INVOICE_REVIEW, vm.uiState.value.currentScreen)
        vm.completeCashSale(false)
        assertTrue(vm.uiState.value.checkoutErrorEn.orEmpty().contains("Session or warehouse changed"))
        showCashScreen.value = true
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("complete_sale_button").assertIsNotEnabled()
        showCashScreen.value = false
        flow.value = flow.value.copy(warehouseAvailabilityScope = authScope)
        composeTestRule.waitForIdle()

        // Cancellation during in-flight replacement resume is refused in UI & VM
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        server!!.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                entered.countDown()
                release.await(5, TimeUnit.SECONDS)
                return MockResponse().setResponseCode(200).setBody(
                    lookupEnvelopeJson(listOf(otherId), listOf(productJson(otherId, availableQuantity = "5.000000")))
                )
            }
        }
        try {
            var replaceCb: Boolean? = null
            vm.resumeSaleDraft(otherDraft.id, allowInsufficientStock = true) { replaceCb = it }
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("cancel_draft_recovery_button").assertIsNotEnabled()
            val basketBeforeCancelAttempt = vm.uiState.value.basket
            vm.clearBasket()
            assertEquals(basketBeforeCancelAttempt, vm.uiState.value.basket)
            assertEquals(recDraft.id, vm.uiState.value.activeRecoveryDraftId)
            release.countDown()
            val deadline = System.currentTimeMillis() + 5000
            while (replaceCb == null && System.currentTimeMillis() < deadline) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }
            assertEquals(true, replaceCb)
        } finally {
            release.countDown()
        }

        // 4. Even with allowInsufficientStock = true, missing unit or stale conversion MUST still fail closed
        runBlocking {
            val unitResponses = java.util.concurrent.ConcurrentLinkedQueue(
                listOf(
                    MockResponse().setResponseCode(200).setBody(
                        lookupEnvelopeJson(listOf(prodId), listOf(productJson(prodId, includeBoxUnit = false)))
                    ),
                    MockResponse().setResponseCode(200).setBody(
                        lookupEnvelopeJson(listOf(prodId), listOf(productJson(prodId, boxConversion = "12.000000")))
                    )
                )
            )
            server!!.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    unitResponses.poll() ?: MockResponse().setResponseCode(404)
            }
            val unitDraft = SaleDraft(
                id = "d_bad_unit",
                titleAr = "وحدة",
                titleEn = "Unit Draft",
                timestamp = "12:05",
                items = listOf(BasketItem(sampleProdProduct(prodId, unitId = boxUnitId.value, conversion = BigDecimal("6")), BigDecimal("1"))),
                warehouseId = warehouseId.value,
                hasExplicitDiscountIntent = true
            )
            flow.value = flow.value.copy(savedDrafts = listOf(unitDraft), basket = emptyList(), activeRecoveryDraftId = null, isRecoveryStockCheckActive = false)
            assertTrue(vm.resumeSaleDraftAsync(unitDraft.id, allowInsufficientStock = true).isFailure)
            assertTrue(vm.resumeSaleDraftAsync(unitDraft.id, allowInsufficientStock = true).isFailure)
            assertTrue(vm.uiState.value.basket.isEmpty())
            assertEquals(listOf(unitDraft), vm.uiState.value.savedDrafts)
        }

        // 5. Demo mode uses live demo stock: strict fails, adjust opens intact & blocks overselling,
        //    and live restock unblocks immediately without re-opening draft
        val demoVm = TraderViewModel(OfflineDemoTraderRepository())
        val prod = demoVm.uiState.value.products.first { it.isStockTracked && it.stockCountExact >= BigDecimal("3") }
        demoVm.addProductToBasket(prod, 3)
        assertTrue(demoVm.saveCurrentBasketAsDraft("Demo stock draft"))
        val demoDraft = demoVm.uiState.value.savedDrafts.first()
        val demoFlow = stateFlow(demoVm)
        demoFlow.value = demoFlow.value.copy(
            products = demoFlow.value.products.map {
                if (it.id == prod.id) it.copy(stockCountExact = BigDecimal.ONE, stockCount = 1) else it
            }
        )
        assertFalse(demoVm.resumeSaleDraft(demoDraft.id))
        assertTrue(demoVm.uiState.value.basket.isEmpty())
        assertTrue(demoVm.resumeSaleDraft(demoDraft.id, allowInsufficientStock = true) {})
        assertEquals(BigDecimal("3"), demoVm.uiState.value.basket.single().quantity)
        assertTrue(demoVm.uiState.value.hasInsufficientBasketStock)
        assertTrue(demoVm.uiState.value.savedDrafts.any { it.id == demoDraft.id })
        demoVm.updateCashInputText("500.00")
        val demoInvoicesBefore = demoVm.uiState.value.invoices
        demoVm.completeCashSale()
        assertEquals(demoInvoicesBefore, demoVm.uiState.value.invoices)

        // Restocking live demo products immediately resolves shortage
        demoFlow.value = demoFlow.value.copy(
            products = demoFlow.value.products.map {
                if (it.id == prod.id) it.copy(stockCountExact = BigDecimal("5"), stockCount = 5) else it
            }
        )
        assertFalse(demoVm.uiState.value.hasInsufficientBasketStock)
        demoVm.navigateTo(TraderScreen.CASH_PAYMENT)
        assertEquals(TraderScreen.CASH_PAYMENT, demoVm.uiState.value.currentScreen)
    }

    @Test
    fun fractionalReductionAndUnitLabels_workInEnAndArWithoutClippedWarnings() {
        val ids = validUlidList(2)
        val kgId = ids[0]
        val subUnitId = ids[1]

        val vm = TraderViewModel(createProdRepo(checkout = true))
        val flow = stateFlow(vm)
        val kgProd = sampleProdProduct(kgId, price = BigDecimal("10.00"), stock = BigDecimal("1.25")).copy(
            unitAr = "كغم",
            unitEn = "KG"
        )
        val subProd = sampleProdProduct(subUnitId, price = BigDecimal("8.00"), stock = BigDecimal("0.5")).copy(
            unitAr = "لتر",
            unitEn = "L"
        )
        val kgLine = BasketItem(kgProd, BigDecimal("2.5"), unitPriceExact = BigDecimal("10.00"))
        val subLine = BasketItem(subProd, BigDecimal("0.75"), unitPriceExact = BigDecimal("8.00"))
        val fracDraft = SaleDraft(
            id = "d_frac",
            titleAr = "مسودة كسرية",
            titleEn = "Fractional Draft",
            timestamp = "12:15",
            items = listOf(kgLine, subLine),
            warehouseId = warehouseId.value,
            hasExplicitDiscountIntent = true
        )
        val authScope = vm.uiState.value.activeWarehouseScope
        flow.value = flow.value.copy(
            language = AppLanguage.AR,
            savedDrafts = listOf(fracDraft),
            basket = listOf(kgLine, subLine),
            activeRecoveryDraftId = fracDraft.id,
            isRecoveryStockCheckActive = true,
            warehouseAvailabilityScope = authScope,
            warehouseAvailabilityByProduct = mapOf(
                kgId to com.example.viewmodel.ScopedProductAvailability(true, BigDecimal("1.25")),
                subUnitId to com.example.viewmodel.ScopedProductAvailability(true, BigDecimal("0.5"))
            )
        )

        composeTestRule.setContent {
            val st by vm.uiState.collectAsState()
            SmallTraderTheme(darkTheme = st.isDarkTheme, isRtl = st.language.isRtl) {
                InvoiceReviewScreen(
                    state = st,
                    onAddMoreItems = {},
                    onIncrementProduct = { vm.addProductToBasket(it, 1) },
                    onDecrementProduct = vm::decrementProductInBasket,
                    onRemoveProduct = vm::removeProductFromBasket,
                    onSelectDiscountPreset = vm::selectDiscountPreset,
                    onUpdateCustomDiscount = vm::updateCustomDiscountText,
                    onUpdateCustomerNote = vm::updateCustomerNote,
                    onAssignCustomer = vm::assignCustomerToSale,
                    onProceedToCashPayment = {},
                    onIncrementLine = vm::incrementBasketLine,
                    onDecrementLine = vm::decrementBasketLine,
                    onRemoveLine = vm::removeBasketLine,
                    onCancelDraftRecovery = vm::clearBasket,
                    onUpdateLineQuantity = { lineId, qty -> vm.updateBasketLineQuantity(lineId, qty) }
                )
            }
        }
        composeTestRule.waitForIdle()

        // AR warning shows exact unit label (1.25 كغم) and precise fractional reduction buttons
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("line_stock_shortage_${kgLine.lineId}"))
        composeTestRule.onNodeWithTag("line_stock_shortage_${kgLine.lineId}").assertTextContains("1.25 كغم", substring = true)
        composeTestRule.onNodeWithTag("reduce_to_available_${kgLine.lineId}").assertIsDisplayed()

        // Switch to EN and verify unit label + fractional edit dialog (2.5 -> 1.25) and one-tap reduce (0.75 -> 0.5)
        vm.setLanguage(AppLanguage.EN)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("line_stock_shortage_${kgLine.lineId}").assertTextContains("1.25 KG", substring = true)
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("qty_line_${kgLine.lineId}"))
        composeTestRule.onNodeWithTag("qty_line_${kgLine.lineId}").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("edit_line_quantity_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("edit_line_quantity_input").performTextReplacement("1.25")
        composeTestRule.onNodeWithTag("confirm_line_quantity_button").performClick()
        composeTestRule.waitForIdle()
        assertEquals(0, BigDecimal("1.25").compareTo(vm.uiState.value.basket.first { it.lineId == kgLine.lineId }.quantity))

        // Reduce sub-unit 0.75 L -> 0.5 L without deleting the line
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("reduce_to_available_${subLine.lineId}"))
        composeTestRule.onNodeWithTag("reduce_to_available_${subLine.lineId}").performClick()
        composeTestRule.waitForIdle()
        assertEquals(0, BigDecimal("0.5").compareTo(vm.uiState.value.basket.first { it.lineId == subLine.lineId }.quantity))
        assertFalse(vm.uiState.value.hasInsufficientBasketStock)
        composeTestRule.onNodeWithTag("proceed_to_cash_payment_button").assertIsEnabled()
    }

    @Test
    fun switchUserSession_clearsRecoveryBasketAndPrivateDetailsAcrossActorOrScopeTransitions_preservesDraftOrdinaryBasketAndHeldOutbox() {
        // 1. Demo actor switch during active overstock recovery resets recovery basket & private details,
        //    preserves original draft within rightful scope, and blocks subsequent payment attempt.
        val demoRepo = OfflineDemoTraderRepository()
        val demoVm = TraderViewModel(demoRepo)
        val owner = demoVm.uiState.value.currentSession
        val cashier = demoVm.uiState.value.availableUsers.first { it.role == UserRole.CASHIER }
        val demoProd = demoVm.uiState.value.products.first { it.isStockTracked && it.stockCountExact >= BigDecimal("4") }
        val demoCustomer = demoVm.uiState.value.customers.first()

        demoVm.addProductToBasket(demoProd, 4)
        demoVm.assignCustomerToSale(demoCustomer)
        demoVm.updateCustomerNote("Private VIP delivery note")
        demoVm.selectDiscountPreset(DiscountPreset.PERCENT_10)
        assertTrue(demoVm.saveCurrentBasketAsDraft("Owner overstock draft"))
        val demoDraft = demoVm.uiState.value.savedDrafts.first()

        runBlocking {
            assertTrue(
                demoRepo.adjustProductStock(
                    productId = demoProd.id,
                    adjustment = -(demoProd.stockCount - 1),
                    reason = "Simulate shortage",
                    operator = owner
                ).isSuccess
            )
        }
        demoVm.syncFromRepository()
        assertTrue(demoVm.resumeSaleDraft(demoDraft.id, allowInsufficientStock = true) {})
        demoVm.updateCashInputText("250.00")
        demoVm.navigateTo(TraderScreen.INVOICE_REVIEW)
        assertTrue(demoVm.uiState.value.isDraftRecoveryActive)
        assertTrue(demoVm.uiState.value.hasInsufficientBasketStock)
        assertEquals(demoCustomer.id, demoVm.uiState.value.selectedCustomerId)
        assertEquals("Private VIP delivery note", demoVm.uiState.value.customerNote)
        assertEquals(DiscountPreset.PERCENT_10, demoVm.uiState.value.discountPreset)

        // Switch actor while overstock recovery basket is loaded
        demoVm.switchUserSession(cashier)
        val afterActorSwitch = demoVm.uiState.value
        assertEquals(cashier, afterActorSwitch.currentSession)
        assertFalse(afterActorSwitch.isDraftRecoveryActive)
        assertNull(afterActorSwitch.activeRecoveryDraftId)
        assertFalse(afterActorSwitch.isRecoveryStockCheckActive)
        assertTrue("Overstock recovery basket must NOT carry over across actor switch", afterActorSwitch.basket.isEmpty())
        assertNull("Customer selection must NOT carry over across actor switch", afterActorSwitch.selectedCustomerId)
        assertEquals("Customer note must NOT carry over across actor switch", "", afterActorSwitch.customerNote)
        assertEquals(DiscountPreset.NONE, afterActorSwitch.discountPreset)
        assertEquals("", afterActorSwitch.customDiscountText)
        assertEquals("", afterActorSwitch.cashInputText)
        assertTrue("Original draft must remain preserved within demo scope", afterActorSwitch.savedDrafts.any { it.id == demoDraft.id })

        // New actor payment attempt after switch must post zero sales
        val demoInvoicesBefore = afterActorSwitch.invoices.size
        demoVm.updateCashInputText("500.00")
        demoVm.navigateTo(TraderScreen.CASH_PAYMENT)
        demoVm.completeCashSale(asCreditDebt = false)
        demoVm.completeCashSale(asCreditDebt = true)
        assertEquals(demoInvoicesBefore, demoVm.uiState.value.invoices.size)
        assertTrue(demoVm.uiState.value.basket.isEmpty())
        assertTrue(demoVm.uiState.value.savedDrafts.any { it.id == demoDraft.id })

        // Switching back to original actor still preserves original draft in savedDrafts
        demoVm.switchUserSession(owner)
        assertTrue(demoVm.uiState.value.savedDrafts.any { it.id == demoDraft.id })

        // 2. Ordinary non-recovery basket remains preserved across actor switch per existing policy
        val okProd = demoVm.uiState.value.products.first { it.isStockTracked && it.stockCountExact >= BigDecimal("2") && it.id != demoProd.id }
        demoVm.addProductToBasket(okProd, 1)
        assertFalse(demoVm.uiState.value.isDraftRecoveryActive)
        demoVm.switchUserSession(cashier)
        assertEquals(1, demoVm.uiState.value.basket.size)
        assertEquals(okProd.id, demoVm.uiState.value.basket.single().product.id)

        // 3. Production scope transition (warehouse change with same UserSession) clears recovery basket
        //    and private details, preserves original draft in savedDrafts, and blocks payment attempt.
        val prodId = validUlidList(1).single()
        server!!.enqueue(
            MockResponse().setResponseCode(200).setBody(
                lookupEnvelopeJson(
                    requestedIds = listOf(prodId),
                    productsJson = listOf(productJson(prodId, availableQuantity = "1.000000", includeBoxUnit = false))
                )
            )
        )
        var currentWh = warehouseId.value
        val baseProdRepo = createProdRepo(checkout = true)
        val scopedRepo = object : TraderRepository by baseProdRepo {
            override fun activeWarehouseId(): String? = currentWh
        }
        val prodVm = TraderViewModel(scopedRepo)
        val prodFlow = stateFlow(prodVm)
        val prodItem = sampleProdProduct(prodId, stock = BigDecimal("5"))
        val prodCustomer = Customer(
            id = "01JCV8X9MCUST0000000000002",
            nameAr = "زبون إنتاج",
            nameEn = "Prod Customer",
            balanceExact = BigDecimal.ZERO,
            creditLimitExact = BigDecimal("500.00"),
            isDetailLoaded = true
        )
        val prodDraft = SaleDraft(
            id = "prod_rec_draft",
            titleAr = "مسودة إنتاج",
            titleEn = "Prod Recovery Draft",
            timestamp = "12:40",
            items = listOf(BasketItem(prodItem, BigDecimal("4"))),
            customerId = prodCustomer.id,
            customerNote = "Prod private note",
            discountPreset = DiscountPreset.NONE,
            warehouseId = warehouseId.value,
            hasExplicitDiscountIntent = true
        )
        prodFlow.value = prodFlow.value.copy(
            products = listOf(prodItem),
            customers = listOf(prodCustomer),
            savedDrafts = listOf(prodDraft)
        )
        assertTrue(runBlocking { prodVm.resumeSaleDraftAsync(prodDraft.id, allowInsufficientStock = true).isSuccess })
        prodVm.updateCashInputText("100.00")
        assertTrue(prodVm.uiState.value.isDraftRecoveryActive)
        assertTrue(prodVm.uiState.value.hasInsufficientBasketStock)

        // Warehouse transition with same session object
        currentWh = otherWarehouseId.value
        prodVm.switchUserSession(prodVm.uiState.value.currentSession)
        val afterScopeSwitch = prodVm.uiState.value
        assertFalse(afterScopeSwitch.isDraftRecoveryActive)
        assertNull(afterScopeSwitch.activeRecoveryDraftId)
        assertFalse(afterScopeSwitch.isRecoveryStockCheckActive)
        assertTrue("Recovery basket must NOT carry over across warehouse scope change", afterScopeSwitch.basket.isEmpty())
        assertNull(afterScopeSwitch.selectedCustomerId)
        assertEquals("", afterScopeSwitch.customerNote)
        assertEquals("", afterScopeSwitch.cashInputText)
        assertEquals(listOf(prodDraft), afterScopeSwitch.savedDrafts)

        // Payment attempt after scope transition does nothing and makes zero extra server calls
        val reqCountBeforePay = server!!.requestCount
        val prodInvoicesBefore = prodVm.uiState.value.invoices.size
        prodVm.updateCashInputText("100.00")
        prodVm.completeCashSale(asCreditDebt = false)
        assertEquals(prodInvoicesBefore, prodVm.uiState.value.invoices.size)
        assertEquals(reqCountBeforePay, server!!.requestCount)

        // 4. Held / outbox protection: switchUserSession must not wipe held or submitting sale state
        val heldEventId = "550e8400-e29b-41d4-a716-446655440099"
        val heldLine = BasketItem(prodItem, BigDecimal("1"))
        val heldReceipt = InvoiceRecord(
            id = "held_inv_1",
            invoiceNumber = 1099,
            timestamp = "12:45",
            items = listOf(heldLine),
            subtotalExact = BigDecimal("10.00"),
            discountExact = BigDecimal.ZERO,
            netTotalExact = BigDecimal("10.00"),
            cashReceivedExact = BigDecimal("10.00"),
            changeReturnedExact = BigDecimal.ZERO,
            customerId = prodCustomer.id,
            customerNote = "Held customer",
            cashierNameAr = "أمين الصندوق",
            cashierNameEn = "Cashier",
            clientEventId = heldEventId,
            outboxStatus = "unknown_ack"
        )
        prodFlow.value = prodFlow.value.copy(
            basket = listOf(heldLine),
            activeReceipt = heldReceipt,
            isPaymentUnverifiedHold = true,
            isSubmittingSale = false,
            currentSaleClientEventId = heldEventId,
            activeRecoveryDraftId = prodDraft.id,
            selectedCustomerId = prodCustomer.id,
            currentScreen = TraderScreen.CASH_PAYMENT
        )
        val otherActor = UserSession(
            id = "01JCV8X9M8T1V2W3X4Y5Z67899",
            name = "Other Cashier",
            username = "other_cashier",
            role = UserRole.CASHIER,
            branchNameAr = "الفرع",
            branchNameEn = "Branch",
            isDemoSession = false,
            permissions = setOf("pos.sale")
        )
        val snapshotBeforeHeldSwitch = prodVm.uiState.value
        prodVm.switchUserSession(otherActor)
        assertEquals("Held/outbox sale must block actor switch and preserve state", snapshotBeforeHeldSwitch, prodVm.uiState.value)

        prodFlow.value = prodFlow.value.copy(isPaymentUnverifiedHold = false, isSubmittingSale = true)
        val snapshotBeforeSubmitSwitch = prodVm.uiState.value
        prodVm.switchUserSession(otherActor)
        assertEquals("In-flight sale submission must block actor switch and preserve state", snapshotBeforeSubmitSwitch, prodVm.uiState.value)
    }

    @Test
    @Config(sdk = [35], qualifiers = "ar-rEG-w320dp-h640dp-mdpi")
    fun invoiceReviewScreen_narrow320dp_shortageStatusAndReduceActionSpanFullWidthInArAndEn() {
        val id = validUlidList(1).single()
        val vm = TraderViewModel(createProdRepo(checkout = true))
        val flow = stateFlow(vm)
        val kgProd = sampleProdProduct(id, price = BigDecimal("10.00"), stock = BigDecimal("1.25")).copy(
            unitAr = "كغم",
            unitEn = "KG"
        )
        val kgLine = BasketItem(kgProd, BigDecimal("2.5"), unitPriceExact = BigDecimal("10.00"))
        val draft = SaleDraft(
            id = "d_320dp",
            titleAr = "مسودة ضيقة",
            titleEn = "Narrow Draft",
            timestamp = "12:20",
            items = listOf(kgLine),
            warehouseId = warehouseId.value,
            hasExplicitDiscountIntent = true
        )
        val authScope = vm.uiState.value.activeWarehouseScope
        flow.value = flow.value.copy(
            language = AppLanguage.AR,
            savedDrafts = listOf(draft),
            basket = listOf(kgLine),
            activeRecoveryDraftId = draft.id,
            isRecoveryStockCheckActive = true,
            warehouseAvailabilityScope = authScope,
            warehouseAvailabilityByProduct = mapOf(
                id to com.example.viewmodel.ScopedProductAvailability(true, BigDecimal("1.25"))
            )
        )

        composeTestRule.setContent {
            val st by vm.uiState.collectAsState()
            SmallTraderTheme(darkTheme = st.isDarkTheme, isRtl = st.language.isRtl) {
                InvoiceReviewScreen(
                    state = st,
                    onAddMoreItems = {},
                    onIncrementProduct = { vm.addProductToBasket(it, 1) },
                    onDecrementProduct = vm::decrementProductInBasket,
                    onRemoveProduct = vm::removeProductFromBasket,
                    onSelectDiscountPreset = vm::selectDiscountPreset,
                    onUpdateCustomDiscount = vm::updateCustomDiscountText,
                    onUpdateCustomerNote = vm::updateCustomerNote,
                    onAssignCustomer = vm::assignCustomerToSale,
                    onProceedToCashPayment = {},
                    onIncrementLine = vm::incrementBasketLine,
                    onDecrementLine = vm::decrementBasketLine,
                    onRemoveLine = vm::removeBasketLine,
                    onCancelDraftRecovery = vm::clearBasket,
                    onUpdateLineQuantity = { lineId, qty -> vm.updateBasketLineQuantity(lineId, qty) }
                )
            }
        }
        composeTestRule.waitForIdle()

        // AR (RTL) at 320dp: shortage status & reduce action span full row width with >=44dp touch targets
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("line_stock_shortage_${kgLine.lineId}"))
        val lineBoundsAr = composeTestRule.onNodeWithTag("invoice_line_${kgLine.lineId}", useUnmergedTree = true).getBoundsInRoot()
        val shortageBoundsAr = composeTestRule.onNodeWithTag("line_stock_shortage_${kgLine.lineId}", useUnmergedTree = true).getBoundsInRoot()
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("reduce_to_available_${kgLine.lineId}"))
        val reduceBoundsAr = composeTestRule.onNodeWithTag("reduce_to_available_${kgLine.lineId}", useUnmergedTree = true).getBoundsInRoot()
        val lineWidthAr = (lineBoundsAr.right - lineBoundsAr.left).value
        val shortageWidthAr = (shortageBoundsAr.right - shortageBoundsAr.left).value
        val reduceWidthAr = (reduceBoundsAr.right - reduceBoundsAr.left).value
        val reduceHeightAr = (reduceBoundsAr.bottom - reduceBoundsAr.top).value

        composeTestRule.onNodeWithTag("line_stock_shortage_${kgLine.lineId}").assertIsDisplayed().assertTextContains("1.25 كغم", substring = true)
        composeTestRule.onNodeWithTag("reduce_to_available_${kgLine.lineId}").assertIsDisplayed().assertIsEnabled()
        assertTrue("AR 320dp: shortage status ($shortageWidthAr) must span full row ($lineWidthAr)", shortageWidthAr >= lineWidthAr * 0.8f)
        assertTrue("AR 320dp: reduce button ($reduceWidthAr) must span full row ($lineWidthAr)", reduceWidthAr >= lineWidthAr * 0.8f)
        assertTrue("AR 320dp: reduce button height ($reduceHeightAr) must be >= 44dp", reduceHeightAr >= 44f)
        for (tag in listOf("remove_line_${kgLine.lineId}", "dec_line_${kgLine.lineId}", "qty_line_${kgLine.lineId}", "inc_line_${kgLine.lineId}")) {
            val b = composeTestRule.onNodeWithTag(tag, useUnmergedTree = true).getBoundsInRoot()
            assertTrue("AR 320dp: $tag must stay >= 44dp tall", (b.bottom - b.top) >= 44.dp)
            assertTrue("AR 320dp: $tag must stay >= 44dp wide", (b.right - b.left) >= 44.dp)
        }

        // EN (LTR) at 320dp: shortage status & reduce action stay full width and reduce resolves shortage
        vm.setLanguage(AppLanguage.EN)
        composeTestRule.waitForIdle()
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("line_stock_shortage_${kgLine.lineId}"))
        val lineBoundsEn = composeTestRule.onNodeWithTag("invoice_line_${kgLine.lineId}", useUnmergedTree = true).getBoundsInRoot()
        val shortageBoundsEn = composeTestRule.onNodeWithTag("line_stock_shortage_${kgLine.lineId}", useUnmergedTree = true).getBoundsInRoot()
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("reduce_to_available_${kgLine.lineId}"))
        val reduceBoundsEn = composeTestRule.onNodeWithTag("reduce_to_available_${kgLine.lineId}", useUnmergedTree = true).getBoundsInRoot()
        val lineWidthEn = (lineBoundsEn.right - lineBoundsEn.left).value
        val shortageWidthEn = (shortageBoundsEn.right - shortageBoundsEn.left).value
        val reduceWidthEn = (reduceBoundsEn.right - reduceBoundsEn.left).value
        val reduceHeightEn = (reduceBoundsEn.bottom - reduceBoundsEn.top).value

        composeTestRule.onNodeWithTag("line_stock_shortage_${kgLine.lineId}").assertIsDisplayed().assertTextContains("1.25 KG", substring = true)
        assertTrue("EN 320dp: shortage status ($shortageWidthEn) must span full row ($lineWidthEn)", shortageWidthEn >= lineWidthEn * 0.8f)
        assertTrue("EN 320dp: reduce button ($reduceWidthEn) must span full row ($lineWidthEn)", reduceWidthEn >= lineWidthEn * 0.8f)
        assertTrue("EN 320dp: reduce button height ($reduceHeightEn) must be >= 44dp", reduceHeightEn >= 44f)

        composeTestRule.onNodeWithTag("reduce_to_available_${kgLine.lineId}").performClick()
        composeTestRule.waitForIdle()
        assertEquals(0, BigDecimal("1.25").compareTo(vm.uiState.value.basket.single().quantity))
        assertFalse(vm.uiState.value.hasInsufficientBasketStock)
        composeTestRule.onNodeWithTag("proceed_to_cash_payment_button").assertIsEnabled()
    }
}
