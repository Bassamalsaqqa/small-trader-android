package com.example

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.data.CurrentAuthScope
import com.example.data.ProductionTraderRepository
import com.example.data.mobile.client.MobileMerchantApiClient
import com.example.data.mobile.contract.ClientUuid
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.readclient.http.OkHttpTransport
import com.example.model.AppLanguage
import com.example.model.BasketItem
import com.example.model.InvoiceRecord
import com.example.model.SaleDraft
import com.example.ui.components.SimulatedBarcodeScannerSheet
import com.example.ui.screens.InvoiceReviewScreen
import com.example.ui.screens.NewSaleScreen
import com.example.ui.screens.ReceiptScreen
import com.example.ui.theme.SmallTraderTheme
import com.example.viewmodel.TraderUiState
import com.example.viewmodel.TraderViewModel
import java.math.BigDecimal
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
class WarehouseAvailabilityIntegrityTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var server: MockWebServer

    private val companyId = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789A")
    private val actorId = ServerUlid.parse("01JCV8X9M8T1V2W3X4Y5Z67890")
    private val deviceId = ClientUuid.parse("550e8400-e29b-41d4-a716-446655440000")
    private val warehouseId = ServerUlid.parse("01JCV8X9M9A2B3C4D5E6F7G8H9")

    private val productId = "01JCV8X9M6A1B2C3D4E5F60100"
    private val pieceUnitId = "01JCV8X9MBV4W5X6Y7Z8012345"
    private val boxUnitId = "01JCV8X9MC6789ABCDEFGHJKMN"

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    private val repositories = mutableListOf<ProductionTraderRepository>()
    private val viewModels = mutableListOf<TraderViewModel>()

    @After
    fun tearDown() {
        viewModels.forEach { it.viewModelScope.cancel() }
        repositories.forEach { it.close() }
        server.shutdown()
    }

    private val validToken = "1|sanctum_valid_token_test_1234567890_abcdef"

    private fun createProdRepo(generationProvider: () -> Long? = { 1L }): ProductionTraderRepository {
        val origin = server.url("/").toString().trimEnd('/')
        val transport = OkHttpTransport(origin, allowHttpLoopback = true)
        val apiClient = MobileMerchantApiClient(transport, origin) { validToken }
        return ProductionTraderRepository.forTesting(
            apiClient = apiClient,
            permissions = setOf("pos.sale", "sales.invoice.create", "inventory.stock.view"),
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            warehouseId = warehouseId,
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
        ).also { repositories.add(it) }
    }

    private fun catalogJson(
        availableQty: String,
        defaultBox: Boolean = false
    ): String {
        val defUnit = if (defaultBox) {
            """
            "default_unit": {
              "unit_id": "$boxUnitId",
              "product_unit_id": "$boxUnitId",
              "conversion_to_base": "2.000000",
              "sale_price": "20.000000"
            }
            """.trimIndent()
        } else {
            """
            "default_unit": {
              "unit_id": "$pieceUnitId",
              "product_unit_id": "$pieceUnitId",
              "conversion_to_base": "1.000000",
              "sale_price": "10.000000"
            }
            """.trimIndent()
        }
        return """
        {
          "company_id": "${companyId.value}",
          "catalog_snapshot_version": "snap-1",
          "generated_at": "2026-12-01T10:00:00Z",
          "next_cursor": null,
          "has_more": false,
          "products": [
            {
              "id": "$productId",
              "sku": "SKU-WH-1",
              "barcode": "6251110001014",
              "name": "Olive Oil",
              "unit_price": "10.000000",
              "tax_rate": null,
              "tax_rate_id": null,
              "is_tracked": true,
              "available_quantity": "$availableQty",
              "base_unit": {
                "id": "$pieceUnitId",
                "code": "PCS",
                "name": "قطعة"
              },
              $defUnit,
              "units": [
                {
                  "product_unit_id": "$pieceUnitId",
                  "unit_id": "$pieceUnitId",
                  "code": "PCS",
                  "name": "قطعة",
                  "conversion_to_base": "1.000000",
                  "is_base": true,
                  "is_default_sale": ${!defaultBox},
                  "sale_price": "10.000000"
                },
                {
                  "product_unit_id": "$boxUnitId",
                  "unit_id": "$boxUnitId",
                  "code": "BOX",
                  "name": "صندوق",
                  "conversion_to_base": "2.000000",
                  "is_base": false,
                  "is_default_sale": $defaultBox,
                  "sale_price": "20.000000"
                }
              ]
            }
          ]
        }
        """.trimIndent()
    }

    private fun lookupJson(availableQty: String, defaultBox: Boolean = false): String {
        val prodJson = """
        {
          "id": "$productId",
          "sku": "SKU-WH-1",
          "barcode": "6251110001014",
          "name": "Olive Oil",
          "unit_price": "10.000000",
          "tax_rate": null,
          "tax_rate_id": null,
          "is_tracked": true,
          "available_quantity": "$availableQty",
          "base_unit": {
            "id": "$pieceUnitId",
            "code": "PCS",
            "name": "قطعة"
          },
          "default_unit": {
            "unit_id": "${if (defaultBox) boxUnitId else pieceUnitId}",
            "product_unit_id": "${if (defaultBox) boxUnitId else pieceUnitId}",
            "conversion_to_base": "${if (defaultBox) "2.000000" else "1.000000"}",
            "sale_price": "${if (defaultBox) "20.000000" else "10.000000"}"
          },
          "units": [
            {
              "product_unit_id": "$pieceUnitId",
              "unit_id": "$pieceUnitId",
              "code": "PCS",
              "name": "قطعة",
              "conversion_to_base": "1.000000",
              "is_base": true,
              "is_default_sale": ${!defaultBox},
              "sale_price": "10.000000"
            },
            {
              "product_unit_id": "$boxUnitId",
              "unit_id": "$boxUnitId",
              "code": "BOX",
              "name": "صندوق",
              "conversion_to_base": "2.000000",
              "is_base": false,
              "is_default_sale": $defaultBox,
              "sale_price": "20.000000"
            }
          ]
        }
        """.trimIndent()
        return """
        {
          "company_id": "${companyId.value}",
          "generated_at": "2026-12-01T10:00:00Z",
          "lookup_context": {
            "mode": "exact_ids",
            "schema_version": "1",
            "warehouse_id": "${warehouseId.value}",
            "requested_ids": ["$productId"]
          },
          "products": [$prodJson]
        }
        """.trimIndent()
    }

    @Suppress("UNCHECKED_CAST")
    private fun stateFlow(vm: TraderViewModel): MutableStateFlow<TraderUiState> {
        val field = TraderViewModel::class.java.getDeclaredField("_uiState")
        field.isAccessible = true
        return field.get(vm) as MutableStateFlow<TraderUiState>
    }

    private fun awaitScan(vm: TraderViewModel) {
        compose.waitUntil(5_000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            vm.uiState.value.lastScannedBannerEn != null
        }
    }

    @Test
    fun searchRowUsesCatalogStockAndUnitAndScansStillRequireVerifiedUnits() {
        val code = "6251110001014"
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = when {
                request.path.orEmpty().contains("/products/$productId") -> MockResponse().setBody(
                    """{"id":"$productId","sale_unit_id":"$pieceUnitId","sale_barcode":"$code"}"""
                )
                request.path.orEmpty().contains("/products") -> MockResponse().setBody(catalogJson("2.000000"))
                else -> MockResponse().setResponseCode(404)
            }
        }
        val repo = createProdRepo()
        val piece = runBlocking {
            repo.refreshProducts().getOrThrow()
            requireNotNull(repo.resolveSaleBarcode(code))
        }
        val vm = TraderViewModel(repo, AppLanguage.EN).also { viewModels.add(it) }
        val state = stateFlow(vm)
        val box = piece.copy(productUnitId = boxUnitId, conversionToBaseExact = BigDecimal("12"),
            unitEn = "Box", unitAr = "صندوق", priceExact = BigDecimal("45.00"), stockCountExact = BigDecimal.ZERO)
        state.update { it.copy(searchQuery = code, productSearchQuery = code, productSearchResults = listOf(box)) }
        compose.setContent {
            val current by vm.uiState.collectAsState()
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                NewSaleScreen(current, {}, {}, { vm.addProductToBasket(it) }, vm::decrementProductInBasket,
                    {}, {}, {}, {}, {})
            }
        }
        assertEquals(box, state.value.filteredProducts.single())
        assertTrue(state.value.basket.isEmpty())
        compose.onNodeWithTag("catalog_price_$productId", useUnmergedTree = true).assertTextContains("10.00", substring = true)
        compose.onNodeWithText("Only 2 left", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("add_product_$productId").assertIsEnabled().performClick()
        val tapped = state.value.basket.single()
        assertEquals(pieceUnitId, tapped.product.productUnitId)
        assertEquals(BigDecimal.ONE, tapped.quantity)
        assertEquals(piece.priceExact, tapped.unitPriceExact)
        compose.onNodeWithTag("dec_product_$productId").assertIsEnabled().performClick()
        assertTrue(state.value.basket.isEmpty())

        // The verified code cannot override a conflicting selling unit in the active search.
        vm.simulateBarcodeScan(piece)
        awaitScan(vm)
        assertTrue(state.value.isBannerError)
        assertTrue(state.value.lastScannedBannerEn.orEmpty().contains("Could not verify barcode and unit"))
        assertTrue(state.value.basket.isEmpty())
        val sameUnit = piece.copy(priceExact = box.priceExact, stockCountExact = BigDecimal.ZERO)
        state.update { it.copy(productSearchResults = listOf(sameUnit), lastScannedBannerEn = null) }
        vm.simulateBarcodeScan(sameUnit)
        awaitScan(vm)
        assertFalse(state.value.isBannerError)
        val scanned = state.value.basket.single()
        assertEquals(tapped.product, scanned.product)
        assertEquals(tapped.unitPriceExact, scanned.unitPriceExact)
        assertEquals(tapped.quantity, scanned.quantity)

        // Search reports stock, but there is none available for the actual addition.
        state.update { it.copy(basket = emptyList(), products = listOf(piece.copy(stockCountExact = BigDecimal.ZERO)),
            productSearchResults = listOf(piece), lastScannedBannerEn = null) }
        compose.onNodeWithTag("product_card_$productId").assertIsNotEnabled()
        vm.simulateBarcodeScan(piece)
        awaitScan(vm)
        assertTrue(state.value.isBannerError)
        assertTrue(state.value.lastScannedBannerEn.orEmpty().startsWith("Out of stock"))
        assertTrue(state.value.basket.isEmpty())
    }

    @Test
    fun splitWarehouseRestoredAvailabilityGovernsCatalogAddBarcodeScanRowEnablementAndIncrementAcrossUnits() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.contains("ids=") || path.contains("ids%5B") ->
                        MockResponse().setHeader("Content-Type", "application/json").setResponseCode(200).setBody(lookupJson("4.000000"))
                    path.contains("/products/$productId") ->
                        MockResponse().setBody("""{"id":"$productId","sale_unit_id":"$pieceUnitId","sale_barcode":"6251110001014"}""")
                    path.contains("/products") ->
                        MockResponse().setHeader("Content-Type", "application/json").setResponseCode(200).setBody(catalogJson("50.000000"))
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val repo = createProdRepo()
        runBlocking { repo.refreshProducts().getOrThrow() }
        val catalogProduct = repo.getProducts().single()
        assertEquals(0, BigDecimal("50.000000").compareTo(catalogProduct.stockCountExact))

        val vm = TraderViewModel(repo).also { viewModels.add(it) }
        val boxLine = BasketItem(
            product = catalogProduct.copy(
                productUnitId = boxUnitId,
                conversionToBaseExact = BigDecimal("2"),
                unitAr = "صندوق",
                unitEn = "BOX",
                priceExact = BigDecimal("20.00"),
                taxRateExact = BigDecimal.ZERO
            ),
            quantity = BigDecimal.ONE,
            lineId = "line-box"
        )
        val pieceLine = BasketItem(
            product = catalogProduct.copy(
                productUnitId = pieceUnitId,
                conversionToBaseExact = BigDecimal.ONE,
                unitAr = "قطعة",
                unitEn = "PCS",
                priceExact = BigDecimal("10.00"),
                taxRateExact = BigDecimal.ZERO
            ),
            quantity = BigDecimal.ONE,
            lineId = "line-piece"
        )
        vm.setLanguage(AppLanguage.EN)
        val draft = SaleDraft(
            id = "draft-split-wh",
            titleAr = "مسودة",
            titleEn = "Split WH Draft",
            timestamp = "2026-12-01T10:00:00Z",
            warehouseId = warehouseId.value,
            hasExplicitDiscountIntent = true,
            items = listOf(boxLine, pieceLine) // 2 + 1 = 3 base units vs warehouse stock 4, catalog stock 50
        )

        stateFlow(vm).update { it.copy(savedDrafts = listOf(draft)) }
        runBlocking { vm.resumeSaleDraftAsync(draft.id).getOrThrow() }

        // State.products remains untouched at company-wide 50, while retained warehouse availability caps at 4
        assertEquals(0, BigDecimal("50.000000").compareTo(vm.uiState.value.products.single().stockCountExact))
        assertEquals(0, BigDecimal("3").compareTo(vm.uiState.value.basketBaseDemandExact(productId)))

        // Box increment (conv = 2) exceeds remaining base 1 -> rejected against warehouse 4, not catalog 50
        vm.incrementBasketLine("line-box")
        assertTrue(vm.uiState.value.isBannerError)
        assertEquals(0, BigDecimal("3").compareTo(vm.uiState.value.basketBaseDemandExact(productId)))

        // Piece increment (conv = 1) fits remaining base 1 -> brings total base demand to 4
        vm.incrementBasketLine("line-piece")
        assertEquals(0, BigDecimal("4").compareTo(vm.uiState.value.basketBaseDemandExact(productId)))

        // Further catalog add, barcode scan, manual barcode scan, and increment all block at warehouse max 4
        vm.addProductToBasket(catalogProduct, 1)
        assertTrue(vm.uiState.value.isBannerError)
        assertTrue(vm.uiState.value.lastScannedBannerEn.orEmpty().contains("(4)"))
        assertEquals(0, BigDecimal("4").compareTo(vm.uiState.value.basketBaseDemandExact(productId)))

        stateFlow(vm).update { it.copy(lastScannedBannerEn = null) }
        vm.simulateBarcodeScan(catalogProduct)
        awaitScan(vm)
        assertTrue(vm.uiState.value.lastScannedBannerEn.orEmpty().contains("(4)"))
        assertTrue(vm.uiState.value.isBannerError)
        assertEquals(0, BigDecimal("4").compareTo(vm.uiState.value.basketBaseDemandExact(productId)))

        stateFlow(vm).update { it.copy(lastScannedBannerEn = null) }
        vm.updateManualBarcodeInput("6251110001014")
        assertTrue(vm.submitManualBarcode())
        awaitScan(vm)
        assertTrue(vm.uiState.value.lastScannedBannerEn.orEmpty().contains("(4)"))
        assertTrue(vm.uiState.value.isBannerError)
        assertEquals(0, BigDecimal("4").compareTo(vm.uiState.value.basketBaseDemandExact(productId)))

        // Decrement piece by 1 -> base demand becomes 3 -> barcode scan adds back 1 piece up to 4
        vm.decrementBasketLine("line-piece")
        assertEquals(0, BigDecimal("3").compareTo(vm.uiState.value.basketBaseDemandExact(productId)))
        stateFlow(vm).update { it.copy(lastScannedBannerEn = null) }
        vm.simulateBarcodeScan(catalogProduct)
        awaitScan(vm)
        assertEquals(1, vm.uiState.value.scanCountSession)
        assertFalse(vm.uiState.value.isBannerError)
        assertEquals(0, BigDecimal("4").compareTo(vm.uiState.value.basketBaseDemandExact(productId)))

        // Single Compose host switching between NewSaleScreen, SimulatedBarcodeScannerSheet, and InvoiceReviewScreen
        val surfaceMode = MutableStateFlow(0)
        compose.setContent {
            val state by vm.uiState.collectAsState()
            val mode by surfaceMode.collectAsState()
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                when (mode) {
                    0 -> NewSaleScreen(
                        state = state,
                        onSearchQueryChange = {},
                        onSelectCategory = {},
                        onAddProduct = { vm.addProductToBasket(it, 1) },
                        onDecrementProduct = { vm.decrementProductInBasket(it) },
                        onRemoveProduct = {},
                        onClearBasket = {},
                        onOpenScanner = {},
                        onOpenCustomItem = {},
                        onProceedToInvoiceReview = {}
                    )
                    1 -> SimulatedBarcodeScannerSheet(
                        state = state,
                        onDismiss = {},
                        onScanProduct = { vm.simulateBarcodeScan(it) },
                        onScanRandom = {},
                        onManualInputChange = {},
                        onSubmitManual = {}
                    )
                    else -> InvoiceReviewScreen(
                        state = state,
                        onAddMoreItems = {},
                        onIncrementProduct = {},
                        onDecrementProduct = {},
                        onRemoveProduct = {},
                        onSelectDiscountPreset = {},
                        onUpdateCustomDiscount = {},
                        onUpdateCustomerNote = {},
                        onAssignCustomer = {},
                        onProceedToCashPayment = {},
                        onIncrementLine = { vm.incrementBasketLine(it) },
                        onDecrementLine = { vm.decrementBasketLine(it) }
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("inc_product_$productId", useUnmergedTree = true).assertIsNotEnabled()
        compose.onNodeWithText("Max (4)", substring = true, useUnmergedTree = true).assertIsDisplayed()

        // Scanner sheet also shows Max (4) and disables tap
        compose.runOnUiThread {
            vm.setScannerSheetOpen(true)
            surfaceMode.value = 1
        }
        compose.waitForIdle()
        compose.onNodeWithTag("scanner_preset_$productId", useUnmergedTree = true).assertIsNotEnabled()
        compose.onNodeWithText("Max (4)", substring = true, useUnmergedTree = true).assertIsDisplayed()

        // InvoiceReviewScreen disables line increment for both Box and Piece at warehouse max 4
        compose.runOnUiThread { surfaceMode.value = 2 }
        compose.waitForIdle()
        compose.onNodeWithTag("inc_line_line-box", useUnmergedTree = true).performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("inc_line_line-piece", useUnmergedTree = true).performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun splitWarehouseUnselectedBoxRowDisablesWhenRemainingBaseLessThanBoxConversionAndInverseHigherWarehouseWorks() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.contains("ids=") || path.contains("ids%5B") ->
                        MockResponse().setHeader("Content-Type", "application/json").setResponseCode(200).setBody(lookupJson("6.000000", defaultBox = true))
                    path.contains("/products/$productId") ->
                        MockResponse().setBody("""{"id":"$productId","sale_unit_id":"$boxUnitId","sale_barcode":"6251110001014"}""")
                    path.contains("/products") ->
                        MockResponse().setHeader("Content-Type", "application/json").setResponseCode(200).setBody(catalogJson("1.000000", defaultBox = true))
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        // Case A: Inverse higher warehouse stock (6) vs low catalog stock (1) -> allows up to 3 Boxes (6 base)
        var generation = 1L
        val repo = createProdRepo(generationProvider = { generation })
        runBlocking { repo.refreshProducts().getOrThrow() }
        val catalogBox = repo.getProducts().single()
        assertEquals(0, BigDecimal.ONE.compareTo(catalogBox.stockCountExact))
        assertEquals("صندوق", catalogBox.unitAr)
        assertEquals("BOX", catalogBox.unitEn)

        val vm = TraderViewModel(repo).also { viewModels.add(it) }
        vm.setLanguage(AppLanguage.EN)
        val draft = SaleDraft(
            id = "draft-inverse",
            titleAr = "مسودة",
            titleEn = "Inverse WH Draft",
            timestamp = "2026-12-01T10:00:00Z",
            warehouseId = warehouseId.value,
            hasExplicitDiscountIntent = true,
            items = listOf(BasketItem(catalogBox.copy(taxRateExact = BigDecimal.ZERO), BigDecimal.ONE))
        )
        stateFlow(vm).update { it.copy(savedDrafts = listOf(draft)) }
        runBlocking { vm.resumeSaleDraftAsync(draft.id).getOrThrow() }

        // Add 2 more boxes via catalog add & barcode scan -> 3 boxes = 6 base units (succeeds beyond catalog's 1)
        vm.addProductToBasket(catalogBox, 1)
        stateFlow(vm).update { it.copy(lastScannedBannerEn = null) }
        vm.simulateBarcodeScan(catalogBox)
        awaitScan(vm)
        assertEquals(1, vm.uiState.value.scanCountSession)
        assertEquals(0, BigDecimal("6").compareTo(vm.uiState.value.basketBaseDemandExact(productId)))

        // 4th box hits warehouse cap 6
        vm.addProductToBasket(catalogBox, 1)
        assertEquals(0, BigDecimal("6").compareTo(vm.uiState.value.basketBaseDemandExact(productId)))
        assertTrue(vm.uiState.value.isBannerError)

        // Direct catalog/checkout/receipt rendering shows Box packaging, never Piece;
        // also check unselected Box (conv=2) disables card & + add when warehouse has only 1 base unit left
        val receipt = InvoiceRecord(
            id = "inv-box-1",
            invoiceNumber = 10,
            timestamp = "2026-12-01T10:05:00Z",
            items = vm.uiState.value.basket,
            subtotalExact = BigDecimal("60.00"),
            discountExact = BigDecimal.ZERO,
            netTotalExact = BigDecimal("60.00"),
            cashReceivedExact = BigDecimal("60.00"),
            changeReturnedExact = BigDecimal.ZERO,
            customerNote = "",
            cashierNameAr = "Owner",
            cashierNameEn = "Owner",
            isPaidInFull = true,
            remainingDebitExact = BigDecimal.ZERO
        )
        val showSmallWh = MutableStateFlow(false)
        val receiptUiState = vm.uiState.value.copy(activeReceipt = receipt)
        val smallWhState = TraderUiState(
            language = AppLanguage.EN,
            products = listOf(catalogBox.copy(stockCountExact = BigDecimal("1"), stockCount = 1))
        )
        compose.setContent {
            val renderSmall by showSmallWh.collectAsState()
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                if (!renderSmall) {
                    ReceiptScreen(
                        state = receiptUiState,
                        onPrintReceipt = {},
                        onStartNewSale = {},
                        onBackToHome = {}
                    )
                } else {
                    NewSaleScreen(
                        state = smallWhState,
                        onSearchQueryChange = {},
                        onSelectCategory = {},
                        onAddProduct = {},
                        onDecrementProduct = {},
                        onRemoveProduct = {},
                        onClearBasket = {},
                        onOpenScanner = {},
                        onOpenCustomItem = {},
                        onProceedToInvoiceReview = {}
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("toggle_invoice_details_button").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText("BOX", substring = true, useUnmergedTree = true)[0].performScrollTo().assertIsDisplayed()

        compose.runOnUiThread { showSmallWh.value = true }
        compose.waitForIdle()
        compose.onNodeWithTag("add_product_$productId", useUnmergedTree = true).assertIsNotEnabled()
        compose.onNodeWithTag("product_card_$productId", useUnmergedTree = true).assertIsNotEnabled()

        // Generation rotation revokes scope and clears retained warehouse availability
        generation = 2L
        vm.addProductToBasket(catalogBox, 1)
        assertTrue(vm.uiState.value.isScopeInvalidated)
        assertTrue(vm.uiState.value.warehouseAvailabilityByProduct.isEmpty())
    }
}
