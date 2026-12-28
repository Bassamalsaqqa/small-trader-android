package com.example.ui.screens

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.CurrentAuthScope
import com.example.data.ProductionTraderRepository
import com.example.data.mobile.client.MobileMerchantApiClient
import com.example.data.mobile.contract.ClientUuid
import com.example.data.mobile.contract.MoneyAmount
import com.example.data.mobile.contract.NonnegativeDecimalQuantity
import com.example.data.mobile.contract.PositiveDecimalQuantity
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.contract.TaxPercentage
import com.example.data.mobile.outbox.InMemoryMerchantCommandStore
import com.example.data.mobile.readclient.CustomerDirectoryItem
import com.example.data.mobile.readclient.CustomerDirectoryResponse
import com.example.data.mobile.readclient.HttpMethod
import com.example.data.mobile.readclient.ProductBaseUnit
import com.example.data.mobile.readclient.ProductCatalogItem
import com.example.data.mobile.readclient.ProductCatalogResponse
import com.example.data.mobile.readclient.ProductDefaultUnit
import com.example.data.mobile.readclient.ReadClientTransport
import com.example.data.mobile.readclient.TransportRequest
import com.example.data.mobile.readclient.TransportResponse
import com.example.model.AppLanguage
import com.example.model.Customer
import com.example.model.Product
import com.example.model.ProductCategory
import com.example.model.TraderScreen
import com.example.model.UserRole
import com.example.model.UserSession
import com.example.viewmodel.TraderViewModel
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.math.BigDecimal
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProductionServerSearchWiringTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private val companyId = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789A")
    private val actorId = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789B")
    private val deviceId = ClientUuid.parse("550e8400-e29b-41d4-a716-446655440000")
    private val validToken = "bearer_sample_token_length_min_20_chars_xyz"
    private val validScope = CurrentAuthScope(companyId, actorId, deviceId, token = validToken, generation = 1L)

    private val session = UserSession(
        id = "session_test",
        name = "Trader Owner",
        username = "user_01",
        role = UserRole.OWNER,
        branchNameAr = "الفرع الرئيسي",
        branchNameEn = "Main Branch"
    )

    private val baseUnit = ProductBaseUnit(
        id = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789E"),
        code = "PCS",
        name = "حبة"
    )
    private val defaultUnit = ProductDefaultUnit(
        unitId = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789E"),
        productUnitId = baseUnit.id,
        conversionToBase = PositiveDecimalQuantity("1.000000"),
        salePrice = MoneyAmount("10.00")
    )

    private fun createProduct(
        id: String,
        sku: String,
        name: String,
        price: String = "10.00",
        qty: String = "100.000000",
        barcode: String? = null
    ): ProductCatalogItem = ProductCatalogItem(
        id = ServerUlid.parse(id),
        sku = sku,
        barcode = barcode,
        name = name,
        unitPrice = MoneyAmount(price),
        taxRate = TaxPercentage("16.00"),
        taxRateId = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789T"),
        isTracked = true,
        availableQuantity = NonnegativeDecimalQuantity(qty),
        baseUnit = baseUnit,
        defaultUnit = defaultUnit.copy(salePrice = MoneyAmount(price)),
        units = emptyList()
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        ProductionTraderRepository.clearInFlightForTest()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        ProductionTraderRepository.clearInFlightForTest()
    }

    @Test
    fun testLargeCatalog50k_boundedFirst30_andServerSearchBeyondFirst30_cartSurvivesClear() = runTest(testDispatcher) {
        val totalProductsOnServer = 50_000
        val totalCustomersOnServer = 10_000

        // Simulated first 30 products on server
        val first30Products = (1..30).map { i ->
            createProduct(
                id = "01JMBPRD0%017d".format(i),
                sku = "PRD-%05d".format(i),
                name = "صنف محلي رقم $i",
                price = "10.00",
                barcode = "629104820%04d".format(i)
            )
        }

        // Special items located far beyond the first 30 (e.g. index 35000, 45000, 49999)
        val arabicSpecialProduct = createProduct(
            id = "01JMBPRD000000000000045000",
            sku = "PRD-45000",
            name = "زيت زيتون بكر ممتاز 1 لتر",
            price = "35.00",
            qty = "50.000000",
            barcode = "6291048204500"
        )
        val englishSpecialProduct = createProduct(
            id = "01JMBPRD000000000000035000",
            sku = "PRD-35000",
            name = "Flour Premium 1kg",
            price = "5.00",
            qty = "200.000000",
            barcode = "6291048203500"
        )
        val skuBarcodeProduct = createProduct(
            id = "01JMBPRD000000000000049999",
            sku = "SKU-TARGET-99",
            name = "مسحوق غسيل أوتوماتيك 5 كغم",
            price = "45.00",
            qty = "80.000000",
            barcode = "6291048209999"
        )

        val searchedQueries = mutableListOf<String>()
        val productPageRequests = AtomicInteger(0)

        val mockTransport = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                if (request.method == HttpMethod.GET && request.path.endsWith("/products/${skuBarcodeProduct.id.value}")) {
                    return TransportResponse(200, emptyMap(),
                        """{"id":"${skuBarcodeProduct.id.value}","sale_unit_id":"${baseUnit.id.value}","sale_barcode":"${skuBarcodeProduct.barcode}"}""")
                }
                if (request.method == HttpMethod.GET && request.path.endsWith("/products")) {
                    val search = request.queryParams["search"]
                    val limit = request.queryParams["limit"]?.toIntOrNull() ?: 30
                    if (search != null) {
                        searchedQueries.add(search)
                        val matching = when {
                            search.contains("ز") -> listOf(arabicSpecialProduct)
                            search.contains("flour", ignoreCase = true) || search.contains("f", ignoreCase = true) -> listOf(englishSpecialProduct)
                            search.contains("SKU-TARGET") || search.contains("6291048209999") || search.contains("PRD-49999") -> listOf(skuBarcodeProduct)
                            else -> emptyList()
                        }
                        val itemsJson = matching.joinToString(",") { it.toJsonString() }
                        return TransportResponse(
                            200,
                            emptyMap(),
                            """{"company_id":"${companyId.value}","catalog_snapshot_version":"v1","generated_at":"2026-11-22T10:00:00Z","products":[$itemsJson],"has_more":false,"next_cursor":null}"""
                        )
                    } else {
                        productPageRequests.incrementAndGet()
                        val itemsJson = first30Products.joinToString(",") { it.toJsonString() }
                        return TransportResponse(
                            200,
                            emptyMap(),
                            """{"company_id":"${companyId.value}","catalog_snapshot_version":"v1","generated_at":"2026-11-22T10:00:00Z","products":[$itemsJson],"has_more":true,"next_cursor":"cur_p2_offset30"}"""
                        )
                    }
                }
                return TransportResponse(200, emptyMap(), """{"company_id":"${companyId.value}","generated_at":"2026-11-22T10:00:00Z","customers":[],"has_more":false,"next_cursor":null}""")
            }
        }

        val apiClient = MobileMerchantApiClient(mockTransport, "https://api.example.com") { validToken }
        val repo = ProductionTraderRepository.forTesting(
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = InMemoryMerchantCommandStore(),
            authScopeProvider = { validScope },
            ioDispatcher = testDispatcher
        )

        // 1. Initial catalog fetch: must only fetch bounded first 30, never eager all 50k
        repo.refreshProducts()
        advanceUntilIdle()
        val vm = TraderViewModel(repo)
        advanceUntilIdle()
        assertEquals("Initial catalog fetch must request exactly 1 bounded page (30 items)", 1, productPageRequests.get())
        assertEquals("Catalog must contain first 30 items initially", 30, vm.uiState.value.products.size)
        assertTrue("Catalog must indicate has_more=true for 50k items", vm.uiState.value.productsHasMore)

        // 2. Search on server with 1-char Arabic ("ز")
        vm.updateSearchQuery("ز")
        advanceTimeBy(350)
        advanceUntilIdle()
        val filteredArabic = vm.uiState.value.filteredProducts
        assertEquals("Search with 1-char Arabic must return the special product located far beyond first 30", 1, filteredArabic.size)
        assertEquals("PRD-45000", filteredArabic[0].code)
        assertEquals("زيت زيتون بكر ممتاز 1 لتر", filteredArabic[0].nameAr)

        // Add to basket
        vm.addProductToBasket(filteredArabic[0], 2)
        assertEquals("Basket must have 1 item", 1, vm.uiState.value.basket.size)
        assertEquals(2, vm.uiState.value.basket[0].quantity.toInt())

        // 3. Search on server with 1-char English ("f")
        vm.updateSearchQuery("f")
        advanceTimeBy(350)
        advanceUntilIdle()
        val filteredEnglish = vm.uiState.value.filteredProducts
        assertEquals("Search with 1-char English must return the English item located far beyond first 30", 1, filteredEnglish.size)
        assertEquals("Flour Premium 1kg", filteredEnglish[0].nameEn)

        // Add second product to basket
        vm.addProductToBasket(filteredEnglish[0], 1)
        assertEquals("Basket must now have 2 items", 2, vm.uiState.value.basket.size)

        // 4. Search by SKU / Barcode / Code ("6291048209999")
        vm.updateSearchQuery("6291048209999")
        advanceTimeBy(350)
        advanceUntilIdle()
        val filteredBarcode = vm.uiState.value.filteredProducts
        assertEquals("Search by Barcode must return matching item beyond first 30", 1, filteredBarcode.size)
        assertEquals("SKU-TARGET-99", filteredBarcode[0].sku)

        assertEquals("Verified sale barcode", skuBarcodeProduct.barcode, filteredBarcode.single().barcode)

        // Add third product to basket
        vm.addProductToBasket(filteredBarcode[0], 3)
        assertEquals("Basket must now have 3 items", 3, vm.uiState.value.basket.size)

        // 5. CRITICAL INVARIANT: Clearing search query must NOT destroy or clear cart contents!
        vm.clearSearchQuery()
        advanceTimeBy(350)
        advanceUntilIdle()
        assertEquals("Search query must be empty", "", vm.uiState.value.searchQuery)
        assertEquals("Filtered products resets to first 30 products", 30, vm.uiState.value.filteredProducts.size)

        // Basket must STILL contain all 3 added items with their quantities and prices!
        assertEquals("Basket must still contain 3 items after search clear", 3, vm.uiState.value.basket.size)
        assertEquals("Item 1 ID preserved", "01JMBPRD000000000000045000", vm.uiState.value.basket[0].product.id)
        assertEquals("Item 1 qty preserved", 2, vm.uiState.value.basket[0].quantity.toInt())
        assertEquals("Item 2 ID preserved", "01JMBPRD000000000000035000", vm.uiState.value.basket[1].product.id)
        assertEquals("Item 3 ID preserved", "01JMBPRD000000000000049999", vm.uiState.value.basket[2].product.id)
    }

    @Test
    fun testCustomerSearchBeyondFirst30_andCustomerSelectionSurvivesSearchClear() = runTest(testDispatcher) {
        val specialCustomer = CustomerDirectoryItem(
            id = ServerUlid.parse("01JMBCST000000000000008500"),
            code = "CUST-08500",
            name = "طارق العسلي للتجارة",
            phone = "0599887766",
            isWalkIn = false
        )

        var customerSearchedQuery: String? = null
        val pageRequests = mutableListOf<String?>()
        val mockTransport = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                if (request.method == HttpMethod.GET && request.path.endsWith("/customers")) {
                    val search = request.queryParams["search"]
                    customerSearchedQuery = search
                    if (search == "name") {
                        val cursor = request.queryParams["cursor"]
                        pageRequests += cursor
                        if (cursor == "cur_c2") {
                            return TransportResponse(
                                200, emptyMap(),
                                """{"company_id":"${companyId.value}","generated_at":"2026-11-22T10:00:00Z","customers":[${specialCustomer.toJsonString()}],"has_more":false,"next_cursor":null}"""
                            )
                        }
                    }
                    if (search == "changed") {
                        return TransportResponse(
                            200, emptyMap(),
                            """{"company_id":"${companyId.value}","generated_at":"2026-11-22T10:00:00Z","customers":[{"id":"01JMBCST000000000000000001","code":null,"phone":null,"name":"changed","is_walk_in":false}],"has_more":false,"next_cursor":null}"""
                        )
                    }
                    if (search != null && (search.contains("طارق") || search.contains("0599887766"))) {
                        val itemsJson = specialCustomer.toJsonString()
                        return TransportResponse(
                            200,
                            emptyMap(),
                            """{"company_id":"${companyId.value}","generated_at":"2026-11-22T10:00:00Z","customers":[$itemsJson],"has_more":false,"next_cursor":null}"""
                        )
                    }
                    val itemsJson = (1..30).joinToString(",") { i ->
                        """{"id":"01JMBCST0%017d","code":"CUST-%05d","phone":"0595555678","name":"زبون عادي $i","is_walk_in":false}""".format(i, i)
                    }
                    return TransportResponse(
                        200,
                        emptyMap(),
                        """{"company_id":"${companyId.value}","generated_at":"2026-11-22T10:00:00Z","customers":[$itemsJson],"has_more":true,"next_cursor":"cur_c2"}"""
                    )
                }
                return TransportResponse(200, emptyMap(), """{"company_id":"${companyId.value}","catalog_snapshot_version":"v1","generated_at":"2026-11-22T10:00:00Z","products":[],"has_more":false,"next_cursor":null}""")
            }
        }

        val apiClient = MobileMerchantApiClient(mockTransport, "https://api.example.com") { validToken }
        val repo = ProductionTraderRepository.forTesting(
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = InMemoryMerchantCommandStore(),
            authScopeProvider = { validScope },
            permissions = setOf("customers.view", "sales.invoice.create"),
            ioDispatcher = testDispatcher
        )

        // Initial customers load: first 30
        repo.refreshCustomers()
        advanceUntilIdle()
        val vm = TraderViewModel(repo)
        advanceUntilIdle()
        assertEquals(30, vm.uiState.value.customers.size)
        assertTrue(vm.uiState.value.customersHasMore)

        // The server can return an explicit deletion, even for an already-loaded customer.
        vm.searchCustomers("changed")
        advanceUntilIdle()
        val changed = vm.uiState.value.customerSearchResults!!.single()
        assertEquals(null, changed.phone)
        assertEquals(null, changed.code)
        vm.searchCustomers("")
        advanceUntilIdle()
        val cached = vm.uiState.value.customers.single { it.id == changed.id }
        assertEquals(null, cached.phone)
        assertEquals(null, cached.code)

        vm.searchCustomers("name")
        advanceUntilIdle()
        assertEquals(30, vm.uiState.value.customerSearchResults!!.size)
        assertTrue(vm.uiState.value.customerSearchHasMore)
        vm.loadMoreCustomers()
        vm.loadMoreCustomers()
        advanceUntilIdle()
        assertEquals(listOf(null, "cur_c2"), pageRequests)
        assertEquals(31, vm.uiState.value.customerSearchResults!!.size)
        assertFalse(vm.uiState.value.customerSearchHasMore)
        assertEquals(specialCustomer.id.value, vm.uiState.value.customerSearchResults!!.last().id)
        assertEquals(30, vm.uiState.value.customers.size)
        vm.searchCustomers("name")
        advanceUntilIdle()
        vm.loadMoreCustomers()
        vm.searchCustomers("")
        advanceUntilIdle()
        assertEquals(null, vm.uiState.value.customerSearchResults)
        assertFalse(vm.uiState.value.customerSearchHasMore)
        assertEquals(null, vm.uiState.value.customerSearchNextCursor)

        // Search customers on server
        vm.searchCustomers("طارق")
        advanceTimeBy(350)
        advanceUntilIdle()
        assertEquals("طارق", customerSearchedQuery)
        val searchResults = vm.uiState.value.customerSearchResults
        assertNotNull(searchResults)
        assertEquals(1, searchResults!!.size)
        assertEquals("01JMBCST000000000000008500", searchResults[0].id)
        assertEquals("طارق العسلي للتجارة", searchResults[0].nameAr)

        // Select the customer for sale
        vm.assignCustomerToSale(searchResults[0])
        assertEquals("01JMBCST000000000000008500", vm.uiState.value.selectedCustomer?.id)

        // Clearing customer search must NOT unassign selected customer!
        vm.searchCustomers("")
        advanceTimeBy(350)
        advanceUntilIdle()
        assertEquals(null, vm.uiState.value.customerSearchResults)
        assertEquals("Selected customer must survive clearing search", "01JMBCST000000000000008500", vm.uiState.value.selectedCustomer?.id)
    }

    private fun partyRepository(
        transport: ReadClientTransport, extraGrants: Set<String> = emptySet()
    ): ProductionTraderRepository =
        ProductionTraderRepository.forTesting(
            apiClient = MobileMerchantApiClient(transport, "https://api.example.com") { validToken },
            companyId = companyId, actorId = actorId, deviceId = deviceId,
            commandStore = InMemoryMerchantCommandStore(),
            authScopeProvider = { validScope },
            permissions = setOf("customers.view", "vendors.view", "sales.invoice.create") + extraGrants,
            ioDispatcher = testDispatcher
        )

    @Test
    fun completedCustomerSearchCannotReturnAfterDenial() =
        lateCustomerPage(regrant = false, more = false)

    @Test
    fun completedCustomerSearchCannotReturnAfterRegrant() =
        lateCustomerPage(regrant = true, more = false)

    @Test
    fun completedCustomerNextPageCannotReturnAfterRegrant() =
        lateCustomerPage(regrant = true, more = true)

    @OptIn(kotlinx.coroutines.InternalCoroutinesApi::class)
    private fun lateCustomerPage(regrant: Boolean, more: Boolean) = runTest(testDispatcher) {
        // Keep the real debounce on virtual time. Hold Main only while IO is completing the
        // successful search, then let an independent directory denial reach the ViewModel.
        var hold = false
        val pending = ArrayDeque<Runnable>()
        Dispatchers.setMain(object : CoroutineDispatcher(), Delay by testDispatcher {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                if (hold) pending.addLast(block) else testDispatcher.dispatch(context, block)
            }
        })
        var name = "Initial"
        var deny = false
        val searches = mutableListOf<String?>()
        val repo = partyRepository(object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                check(request.method == HttpMethod.GET && request.path.endsWith("/customers"))
                if (deny) return TransportResponse(403, body =
                    """{"error":{"code":"FORBIDDEN","message":"Directory access unavailable"}}""")
                if (request.queryParams["search"] != null) {
                    searches += request.queryParams["cursor"]
                    hold = name == "Retired"
                }
                val row = """{"id":"01JMBCST000000000000008500","name":"$name","code":"A10","phone":null,"is_walk_in":false}"""
                return TransportResponse(200, body =
                    """{"company_id":"${companyId.value}","generated_at":"2026-11-22T10:00:00Z",
                        "customers":[$row],"has_more":true,"next_cursor":"next_$name"}""")
            }
        })
        try {
            repo.refreshCustomers().getOrThrow()
            val vm = TraderViewModel(repo)
            advanceUntilIdle()
            if (more) {
                vm.searchCustomers("A10")
                advanceUntilIdle()
                assertEquals("next_Initial", vm.uiState.value.customerSearchNextCursor)
            }
            name = "Retired"
            if (more) vm.loadMoreCustomers() else vm.searchCustomers("A10")
            advanceUntilIdle()
            hold = false
            // Prove the repository has committed this page, rather than delaying the HTTP response.
            assertEquals("Retired", repo.getCustomers().single().nameEn)
            assertTrue(pending.isNotEmpty())
            assertTrue(if (more) vm.uiState.value.isLoadingMoreCustomers else vm.uiState.value.isSearchingCustomers)
            assertEquals(if (more) "next_Initial" else null, searches.last())

            deny = true
            assertTrue(repo.refreshCustomers().isFailure)
            advanceUntilIdle()
            assertTrue(repo.customerDirectoryAccess.value.denied)
            assertEquals(1L, vm.uiState.value.customerDirectoryRevision)
            assertTrue(vm.uiState.value.customers.isEmpty())
            assertEquals(null, vm.uiState.value.customerSearchResults)
            deny = false
            if (regrant) {
                name = "Reauthorized"
                repo.refreshCustomers().getOrThrow()
                advanceUntilIdle()
                assertFalse(repo.customerDirectoryAccess.value.denied)
                assertEquals(name, vm.uiState.value.customers.single().nameEn)
            }

            while (pending.isNotEmpty()) pending.removeFirst().run()
            advanceUntilIdle()
            val after = vm.uiState.value
            assertEquals("A10", after.customerSearchQuery)
            assertEquals(null, after.customerSearchResults)
            assertEquals(null, after.customerSearchNextCursor)
            assertFalse(after.customerSearchHasMore || after.isSearchingCustomers || after.isLoadingMoreCustomers)
            assertNotNull(after.customerSearchError)
            assertEquals(if (regrant) listOf("Reauthorized") else emptyList<String>(), after.customers.map { it.nameEn })

            // The new search itself may lift denial without advancing its revision.
            name = "Fresh"
            vm.searchCustomers("A10")
            advanceUntilIdle()
            assertFalse(repo.customerDirectoryAccess.value.denied)
            assertEquals(1L, vm.uiState.value.customerDirectoryRevision)
            assertEquals("Fresh", vm.uiState.value.customerSearchResults!!.single().nameEn)
            assertEquals("next_Fresh", vm.uiState.value.customerSearchNextCursor)
            assertEquals(if (more) 3 else 2, searches.size)
        } finally {
            repo.close()
        }
    }

    @Test
    fun completedSupplierSearchCannotReturnAfterDenial() = supplierDelivery(deny = true)

    @Test
    fun completedSupplierSearchCannotReturnAfterRegrant() = supplierDelivery(deny = true, refresh = true)

    @Test
    fun completedSupplierSearchHonorsRedactedRefresh() = supplierDelivery(refresh = true)

    @Test
    fun completedOffPageSupplierSearchHonorsRedactedSearch() = supplierDelivery(offPage = true)

    @Test
    fun visibleSupplierSearchHonorsRedactedRefresh() = supplierDelivery(refresh = true, visible = true)

    @OptIn(kotlinx.coroutines.InternalCoroutinesApi::class)
    private class HeldMain(private val dispatcher: kotlinx.coroutines.test.TestDispatcher) :
        CoroutineDispatcher(), Delay by dispatcher {
        var hold = false
        var inlineDelivery = false
        private val pending = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            when {
                hold -> pending.addLast(block)
                inlineDelivery -> block.run()
                else -> dispatcher.dispatch(context, block)
            }
        }

        fun release() {
            hold = false
            assertTrue(pending.isNotEmpty())
            while (pending.isNotEmpty()) pending.removeFirst().run()
        }
    }

    private fun supplierDelivery(
        deny: Boolean = false, refresh: Boolean = false, offPage: Boolean = false, visible: Boolean = false
    ) = runTest(testDispatcher) {
        val main = HeldMain(testDispatcher)
        Dispatchers.setMain(main)
        var forbidden = false
        var name = "Initial"
        val queries = mutableListOf<String>()
        val repo = partyRepository(object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                check(request.method == HttpMethod.GET && request.path.endsWith("/suppliers"))
                if (forbidden) return TransportResponse(403, body =
                    """{"error":{"code":"FORBIDDEN","message":"Directory access unavailable"}}""")
                request.queryParams["search"]?.let {
                    queries += it
                    main.hold = name == "Nour"
                }
                val amounts = when (name) {
                    "Nour" -> """"balance_owed":"12.34","advances":"0.00""""
                    "Fresh" -> """"balance_owed":"8.90","advances":"1.20""""
                    else -> """"balance_owed":null,"advances":null"""
                }
                val row = """{"id":"01JMBCST000000000000008500","name":"$name","code":"A10",$amounts}"""
                return TransportResponse(200, body =
                    """{"company_id":"${companyId.value}","suppliers":[$row],"has_more":true}""")
            }
        }, setOf("purchasing.cost.view", "vendors.statement.view"))
        try {
            if (!offPage) repo.refreshSuppliers().getOrThrow()
            val vm = TraderViewModel(repo)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.currentSession.canReadVendorBalances())
            name = "Nour"
            vm.searchSuppliers("A10")
            advanceUntilIdle()
            main.hold = false
            assertTrue(vm.uiState.value.isSearchingSuppliers)
            assertEquals(listOf("A10"), queries)
            if (offPage) assertTrue(repo.getSuppliers().isEmpty()) else {
                val accepted = repo.getSuppliers().single()
                assertEquals("Nour", accepted.nameEn)
                assertEquals(BigDecimal("12.34"), accepted.balanceOwedExact)
                assertEquals(BigDecimal("0.00"), accepted.advancesExact)
            }
            if (visible) {
                main.release()
                advanceUntilIdle()
                assertEquals(BigDecimal("12.34"), vm.uiState.value.supplierSearchResults!!.single().balanceOwedExact)
            }
            if (deny) {
                forbidden = true
                assertTrue(repo.refreshSuppliers().isFailure)
                advanceUntilIdle()
                assertTrue(repo.supplierDirectoryAccess.value.denied)
                assertEquals(1L, vm.uiState.value.supplierDirectoryRevision)
                assertTrue(vm.uiState.value.suppliers.isEmpty())
                assertEquals(null, vm.uiState.value.supplierSearchResults)
                forbidden = false
            }
            name = "Redacted"
            if (refresh) {
                repo.refreshSuppliers().getOrThrow()
                advanceUntilIdle()
                assertFalse(repo.supplierDirectoryAccess.value.denied)
                assertEquals(name, repo.getSuppliers().single().nameEn)
                assertEquals(null, repo.getSuppliers().single().balanceOwedExact)
            } else if (offPage) {
                assertEquals(null, repo.searchSuppliers("other").getOrThrow().rows.single().balanceOwedExact)
                assertTrue(repo.getSuppliers().isEmpty())
            }
            if (!visible) main.release()
            advanceUntilIdle()
            val after = vm.uiState.value
            assertEquals("A10", after.supplierSearchQuery)
            assertEquals(if (deny) 1L else 0L, after.supplierDirectoryRevision)
            assertFalse(after.isSearchingSuppliers)
            if (deny) assertNotNull(after.supplierSearchError) else assertEquals(null, after.supplierSearchError)
            if (deny) {
                assertEquals(null, after.supplierSearchResults)
                assertFalse(after.supplierSearchHasMore)
            } else {
                val hit = after.supplierSearchResults!!.single()
                assertEquals("A10", hit.code)
                assertEquals(null, hit.balanceOwedExact)
                assertEquals(null, hit.advancesExact)
                assertTrue(after.supplierSearchHasMore)
            }
            assertEquals(if (refresh) listOf("Redacted") else emptyList<String>(), after.suppliers.map { it.nameEn })

            name = "Fresh"
            if (refresh && !deny) {
                repo.refreshSuppliers().getOrThrow()
                advanceUntilIdle()
                val updated = vm.uiState.value.supplierSearchResults!!.single()
                assertEquals(BigDecimal("8.90"), updated.balanceOwedExact)
                assertEquals(BigDecimal("1.20"), updated.advancesExact)
                assertEquals("A10", vm.uiState.value.supplierSearchQuery)
            }
            vm.searchSuppliers("A10")
            advanceUntilIdle()
            assertFalse(repo.supplierDirectoryAccess.value.denied)
            val fresh = vm.uiState.value.supplierSearchResults!!.single()
            assertEquals("Fresh", fresh.nameEn)
            assertEquals(BigDecimal("8.90"), fresh.balanceOwedExact)
            assertEquals(BigDecimal("1.20"), fresh.advancesExact)
            assertEquals(if (offPage) listOf("A10", "other", "A10") else listOf("A10", "A10"), queries)
        } finally {
            repo.close()
        }
    }

    @Test
    fun completedCustomerSearchHonorsRedactedDetail() = customerDelivery(more = false)

    @Test
    fun customerNextPageKeepsEarlierHitRedacted() = customerDelivery(more = true)

    private fun customerDelivery(more: Boolean) = runTest(testDispatcher) {
        val main = HeldMain(testDispatcher)
        Dispatchers.setMain(main)
        val id = "01JMBCST000000000000008500"
        val second = "01JMBCST000000000000008501"
        var amount = "\"12.34\""
        var delayDelivery = true
        val repo = partyRepository(object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                check(request.method == HttpMethod.GET)
                if (request.path.endsWith("/customers/$id")) return TransportResponse(200, body =
                    """{"id":"$id","name":"Nour","balance":$amount}""")
                check(request.path.endsWith("/customers") && request.queryParams["search"] == "A10")
                val next = request.queryParams["cursor"] == "next_A10"
                main.hold = delayDelivery && next == more
                val key = if (next) second else id
                val row = """{"id":"$key","name":"Match","code":"A10","phone":null,"is_walk_in":false}"""
                return TransportResponse(200, body =
                    """{"company_id":"${companyId.value}","generated_at":"2026-11-22T10:00:00Z",
                       "customers":[$row],"has_more":${!next},"next_cursor":${if (next) "null" else "\"next_A10\""}}""")
            }
        }, setOf("sales.statement.view"))
        try {
            assertEquals(BigDecimal("12.34"), repo.getCustomerDetail(id).getOrThrow().balanceExact)
            val vm = TraderViewModel(repo)
            advanceUntilIdle()
            vm.searchCustomers("A10")
            advanceUntilIdle()
            if (more) {
                assertEquals(BigDecimal("12.34"), vm.uiState.value.customerSearchResults!!.single().balanceExact)
                vm.loadMoreCustomers()
                advanceUntilIdle()
            }
            main.hold = false
            assertEquals("Match", repo.getCustomers().single().nameEn)
            assertTrue(if (more) vm.uiState.value.isLoadingMoreCustomers else vm.uiState.value.isSearchingCustomers)
            amount = "null"
            assertEquals(null, repo.getCustomerDetail(id).getOrThrow().balanceExact)
            advanceUntilIdle()
            if (more) assertEquals(null, vm.uiState.value.customerSearchResults!!.single().balanceExact)
            main.release()
            advanceUntilIdle()
            val after = vm.uiState.value
            assertEquals(0L, after.customerDirectoryRevision)
            assertEquals(null, after.customers.single().balanceExact)
            assertEquals(if (more) listOf(id, second) else listOf(id), after.customerSearchResults!!.map { it.id })
            assertEquals(null, after.customerSearchResults!!.first().balanceExact)
            assertEquals(if (more) null else "next_A10", after.customerSearchNextCursor)
            assertFalse(after.isSearchingCustomers || after.isLoadingMoreCustomers)

            delayDelivery = false
            amount = "\"8.90\""
            repo.getCustomerDetail(id).getOrThrow()
            vm.searchCustomers("A10")
            advanceUntilIdle()
            assertEquals(BigDecimal("8.90"), vm.uiState.value.customerSearchResults!!.single().balanceExact)
        } finally {
            repo.close()
        }
    }

    private val partyId = "01JMBCST000000000000008500"
    private val otherId = "01JMBCST000000000000008501"

    // A supplier can lose statement access and retain access to New bill.
    private inner class PartyTransport(val main: HeldMain) : ReadClientTransport {
        var forbidden = false
        var failDetail = false
        var holdDetail = false
        var omitted = false
        var noHits = false
        var amount = "\"12.34\""
        var advances = "\"0.00\""
        var alias = ""
        var name = "Nour"
        var details = 0

        fun redact() {
            amount = "null"
            advances = "null"
        }

        override fun execute(request: TransportRequest): TransportResponse {
            check(request.method == HttpMethod.GET)
            val kind = if ("/suppliers" in request.path) "suppliers" else "customers"
            val detail = request.path.endsWith("/$kind/$partyId")
            if (!detail && !request.path.endsWith("/$kind")) return TransportResponse(404, body = "{}")
            if (forbidden) return TransportResponse(403, body =
                """{"error":{"code":"FORBIDDEN","message":"Directory unavailable"}}""")
            val searching = request.queryParams["search"] != null
            val id = if (omitted && !detail && !searching) otherId else partyId
            val fields = when {
                kind == "suppliers" -> ""","balance_owed":$amount,"advances":$advances$alias"""
                detail -> ""","balance":$amount"""
                else -> ""
            }
            val row = """{"id":"$id","name":"$name","code":"A10","phone":null,"is_walk_in":false$fields}"""
            if (detail) {
                details++
                if (failDetail) return TransportResponse(503, body = "{}")
                if (holdDetail) main.hold = true
                return TransportResponse(200, body = row)
            }
            val rows = if (searching && noHits) "" else row
            return TransportResponse(200, body =
                """{"company_id":"${companyId.value}","generated_at":"2026-11-22T10:00:00Z",
                   "$kind":[$rows],"has_more":false,"next_cursor":null}""")
        }
    }

    private fun partyCase(
        block: suspend kotlinx.coroutines.test.TestScope.(
            PartyTransport, ProductionTraderRepository, TraderViewModel
        ) -> Unit
    ) = runTest(testDispatcher) {
        val main = HeldMain(testDispatcher)
        Dispatchers.setMain(main)
        val wire = PartyTransport(main)
        val repo = partyRepository(wire, setOf(
            "purchasing.cost.view", "vendors.statement.view", "purchasing.purchase.view",
            "purchasing.purchase.create", "purchasing.purchase.post", "money.receipt.create"
        ))
        try {
            val vm = TraderViewModel(repo)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.currentSession.canReadVendorBalances())
            assertTrue(vm.uiState.value.currentSession.canRecordPurchase())
            block(this, wire, repo, vm)
        } finally {
            repo.close()
        }
    }

    @Test
    fun failedOffPageSupplierDetailFollowsBillSearchAndPartialRegrant() = partyCase { wire, repo, vm ->
        vm.searchSuppliers("A10")
        advanceUntilIdle()
        val original = vm.uiState.value.supplierSearchResults!!.single()
        assertEquals(BigDecimal("12.34"), original.balanceOwedExact)
        wire.failDetail = true
        vm.selectSupplierForDetail(original)
        advanceUntilIdle()
        assertEquals(1, wire.details)
        assertTrue(repo.getSuppliers().isEmpty())
        assertEquals(original, vm.uiState.value.selectedSupplierForDetail)
        vm.openReceivePurchaseDialog(true)
        assertTrue(vm.uiState.value.isReceivePurchaseDialogOpen)
        assertEquals(original.id, vm.uiState.value.purchaseFormSupplierId)
        wire.redact()
        vm.searchSuppliers("Nour")
        advanceUntilIdle()
        assertEquals(null, vm.uiState.value.supplierSearchResults!!.single().balanceOwedExact)
        vm.openReceivePurchaseDialog(false)
        vm.searchSuppliers("")
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isReceivePurchaseDialogOpen)
        val selected = requireNotNull(vm.uiState.value.selectedSupplierForDetail)
        assertEquals(original.id, selected.id)
        assertEquals(null, selected.balanceOwedExact)
        assertEquals(null, selected.advancesExact)
        wire.advances = "\"2.15\""
        vm.searchSuppliers("A10")
        advanceUntilIdle()
        val restored = requireNotNull(vm.uiState.value.selectedSupplierForDetail)
        assertEquals(null, restored.balanceOwedExact)
        assertEquals(BigDecimal("2.15"), restored.advancesExact)
        assertTrue(repo.getSuppliers().isEmpty())
    }

    @Test
    fun heldSupplierDetailCannotRestoreRedactedAmountsAfterPageTurn() = heldDetail(true)

    @Test
    fun heldCustomerDetailCannotRestoreRedactedAmountsAfterPageTurn() = heldDetail(false)

    private fun heldDetail(supplier: Boolean) = partyCase { wire, repo, vm ->
        if (supplier) vm.searchSuppliers("A10") else {
            repo.getCustomerDetail(partyId).getOrThrow()
            vm.searchCustomers("A10")
        }
        advanceUntilIdle()
        wire.name = "Detail"
        wire.holdDetail = true
        if (supplier) vm.selectSupplierForDetail(vm.uiState.value.supplierSearchResults!!.single())
        else vm.selectCustomerForDetail(vm.uiState.value.customerSearchResults!!.single())
        advanceUntilIdle()
        wire.holdDetail = false
        wire.main.hold = false
        // Detail has committed. Hold both the queued row notification and its direct return.
        assertEquals("Detail", if (supplier) repo.getSuppliers().single().nameEn else repo.getCustomers().single().nameEn)
        wire.redact()
        wire.omitted = true
        if (supplier) {
            assertEquals(null, repo.searchSuppliers("bill").getOrThrow().rows.single().balanceOwedExact)
            repo.refreshSuppliers().getOrThrow()
        } else {
            assertEquals(null, repo.getCustomerDetail(partyId).getOrThrow().balanceExact)
            repo.refreshCustomers().getOrThrow()
        }
        wire.main.release()
        advanceUntilIdle()
        val state = vm.uiState.value
        if (supplier) {
            assertEquals(otherId, state.suppliers.single().id)
            val selected = requireNotNull(state.selectedSupplierForDetail)
            assertEquals(partyId, selected.id)
            assertEquals(null, selected.balanceOwedExact)
            assertEquals(null, selected.advancesExact)
            assertEquals(null, state.supplierSearchResults!!.single().balanceOwedExact)
            assertEquals(null, state.supplierSearchResults!!.single().advancesExact)
        } else {
            assertEquals(otherId, state.customers.single().id)
            val selected = requireNotNull(state.selectedCustomerForDetail)
            assertEquals(partyId, selected.id)
            assertEquals(null, selected.balanceExact)
            assertEquals(null, state.customerSearchResults!!.single().balanceExact)
        }
    }

    @Test
    fun visibleOffPageSupplierFollowsIndependentRedactionEvenWithoutDirectoryEmission() = partyCase { wire, repo, vm ->
        vm.searchSuppliers("A10")
        advanceUntilIdle()
        wire.failDetail = true
        vm.selectSupplierForDetail(vm.uiState.value.supplierSearchResults!!.single())
        advanceUntilIdle()
        wire.redact()
        repo.searchSuppliers("Nour").getOrThrow()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.suppliers.isEmpty())
        assertEquals(null, vm.uiState.value.supplierSearchResults!!.single().advancesExact)
        assertEquals(null, requireNotNull(vm.uiState.value.selectedSupplierForDetail).balanceOwedExact)
    }

    @Test
    fun redactionBeforeAnotherPageCannotDisappearWithConflatedCustomerRows() = partyCase { wire, repo, vm ->
        val original = repo.getCustomerDetail(partyId).getOrThrow()
        vm.searchCustomers("A10")
        advanceUntilIdle()
        vm.selectCustomerForDetail(original)
        advanceUntilIdle()
        wire.main.hold = true
        wire.redact()
        repo.getCustomerDetail(partyId).getOrThrow()
        wire.omitted = true
        repo.refreshCustomers().getOrThrow()
        wire.main.release()
        advanceUntilIdle()
        assertEquals(otherId, vm.uiState.value.customers.single().id)
        assertEquals(null, vm.uiState.value.customerSearchResults!!.single().balanceExact)
        assertEquals(null, requireNotNull(vm.uiState.value.selectedCustomerForDetail).balanceExact)
    }

    @Test
    fun staleSupplierTapAfterFastRegrantUsesOnlyReauthorizedRow() = staleTap(true)

    @Test
    fun staleCustomerTapAfterFastRegrantKeepsLinkedSaleAndReauthorizedRow() = staleTap(false)

    private fun staleTap(supplier: Boolean) = partyCase { wire, repo, vm ->
        val vendor = repo.getSupplierDetail(partyId).getOrThrow()
        val customer = repo.getCustomerDetail(partyId).getOrThrow()
        advanceUntilIdle()
        if (!supplier) vm.assignCustomerToSale(customer)
        wire.main.hold = true
        wire.forbidden = true
        suspend fun refresh() = if (supplier) repo.refreshSuppliers() else repo.refreshCustomers()
        assertTrue(refresh().isFailure)
        wire.forbidden = false
        wire.name = "Reauthorized"
        wire.redact()
        refresh().getOrThrow()
        wire.main.release()
        advanceUntilIdle()
        wire.failDetail = true
        if (supplier) {
            vm.selectSupplierForDetail(vendor)
            advanceUntilIdle()
            val selected = requireNotNull(vm.uiState.value.selectedSupplierForDetail)
            assertEquals("Reauthorized", selected.nameEn)
            assertEquals(null, selected.balanceOwedExact)
            assertEquals(null, selected.advancesExact)
            assertEquals(customer, vm.uiState.value.customers.single())
        } else {
            vm.assignCustomerToSale(customer)
            vm.selectCustomerForDetail(customer)
            advanceUntilIdle()
            val state = vm.uiState.value
            assertEquals(partyId, state.selectedCustomerId)
            assertEquals("Reauthorized", requireNotNull(state.selectedCustomer).nameEn)
            assertEquals(null, requireNotNull(state.selectedCustomerForDetail).balanceExact)
            assertEquals(vendor, state.suppliers.single())
        }
    }

    @Test
    fun supplierDirectoryReopensWhenRowsAreConsumedWhileStillDenied() = partyCase { wire, repo, vm ->
        wire.forbidden = true
        assertTrue(repo.refreshSuppliers().isFailure)
        advanceUntilIdle()
        assertEquals(1L, vm.uiState.value.supplierDirectoryRevision)
        wire.forbidden = false
        wire.main.inlineDelivery = true
        repo.refreshSuppliers().getOrThrow()
        wire.main.inlineDelivery = false
        advanceUntilIdle()
        assertFalse(repo.supplierDirectoryAccess.value.denied)
        assertEquals(partyId, repo.getSuppliers().single().id)
        assertEquals(repo.getSuppliers(), vm.uiState.value.suppliers)
    }

    @Test
    fun retiredSupplierQueryNeedsRetryUntilConfirmedEmpty() = retiredQuery(true)

    @Test
    fun retiredCustomerQueryNeedsRetryUntilConfirmedEmpty() = retiredQuery(false)

    private fun retiredQuery(supplier: Boolean) = partyCase { wire, repo, vm ->
        fun search() = if (supplier) vm.searchSuppliers("A10") else vm.searchCustomers("A10")
        fun error() = if (supplier) vm.uiState.value.supplierSearchError else vm.uiState.value.customerSearchError
        suspend fun refresh() = if (supplier) repo.refreshSuppliers() else repo.refreshCustomers()
        search()
        advanceUntilIdle()
        assertEquals(null, error())
        wire.forbidden = true
        assertTrue(refresh().isFailure)
        advanceUntilIdle()
        assertNotNull(error())
        wire.forbidden = false
        refresh().getOrThrow()
        advanceUntilIdle()
        assertNotNull(error())
        wire.noHits = true
        search()
        advanceUntilIdle()
        assertEquals(null, error())
        val state = vm.uiState.value
        assertTrue(if (supplier) state.supplierSearchResults!!.isEmpty() else state.customerSearchResults!!.isEmpty())
    }

    @Test
    fun collectionTapAfterRedactedDetailDoesNotRestoreTheEarlierAmount() = partyCase { wire, repo, vm ->
        val original = repo.getCustomerDetail(partyId).getOrThrow()
        advanceUntilIdle()
        wire.redact()
        repo.getCustomerDetail(partyId).getOrThrow()
        advanceUntilIdle()
        vm.openPaymentCollectionForCustomer(original)
        assertTrue(vm.uiState.value.isPaymentCollectionDialogOpen)
        assertEquals(null, requireNotNull(vm.uiState.value.selectedCustomerForDetail).balanceExact)
    }

    @Test
    fun explicitNullSupplierOwedNeverFallsThroughToLegacyBalance() = partyCase { wire, repo, _ ->
        wire.redact()
        wire.alias = ""","balance":"91.23""""
        assertEquals(null, repo.searchSuppliers("Nour").getOrThrow().rows.single().balanceOwedExact)
        assertEquals(null, repo.getSupplierDetail(partyId).getOrThrow().balanceOwedExact)
    }

    @Test
    fun typedSupplierSearchCannotCrossDenialDuringDebounce() = retiredDebounce(true)

    @Test
    fun typedCustomerSearchCannotCrossDenialDuringDebounce() = retiredDebounce(false)

    private fun retiredDebounce(supplier: Boolean) = partyCase { wire, repo, vm ->
        if (supplier) vm.searchSuppliers("A10") else vm.searchCustomers("A10")
        advanceTimeBy(100)
        wire.forbidden = true
        suspend fun refresh() = if (supplier) repo.refreshSuppliers() else repo.refreshCustomers()
        assertTrue(refresh().isFailure)
        wire.forbidden = false
        refresh().getOrThrow()
        advanceUntilIdle()
        val state = vm.uiState.value
        assertEquals(null, if (supplier) state.supplierSearchResults else state.customerSearchResults)
        assertNotNull(if (supplier) state.supplierSearchError else state.customerSearchError)
        assertFalse(state.isSearchingSuppliers || state.isSearchingCustomers)
    }

    @Test
    fun fixtureGrantRestoresOnlyTheCurrentNamedCustomerAndSupplier() = partyCase { wire, repo, vm ->
        val customer = repo.getCustomerDetail(partyId).getOrThrow()
        repo.getSupplierDetail(partyId).getOrThrow()
        advanceUntilIdle()
        val session = vm.uiState.value.currentSession
        vm.assignCustomerToSale(customer)
        vm.switchUserSession(session.copy(permissions = setOf("sales.invoice.create")))
        assertEquals(partyId, vm.uiState.value.selectedCustomerId)
        assertTrue(vm.uiState.value.needsCustomerDecision)
        wire.name = "Current"
        wire.redact()
        repo.getCustomerDetail(partyId).getOrThrow()
        repo.getSupplierDetail(partyId).getOrThrow()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.customers.isEmpty())
        assertTrue(vm.uiState.value.suppliers.isEmpty())
        vm.switchUserSession(session)
        advanceUntilIdle()
        val state = vm.uiState.value
        assertEquals(partyId, state.selectedCustomerId)
        assertEquals("Current", requireNotNull(state.selectedCustomer).nameEn)
        assertEquals(null, requireNotNull(state.selectedCustomer).balanceExact)
        assertEquals("Current", state.suppliers.single().nameEn)
        assertEquals(null, state.suppliers.single().balanceOwedExact)
        assertEquals(null, state.suppliers.single().advancesExact)
    }

    @Test
    fun oldOffPageChoicesCannotRecreateRetiredIdentities() = partyCase { wire, repo, vm ->
        val customer = repo.getCustomerDetail(partyId).getOrThrow()
        val vendor = repo.getSupplierDetail(partyId).getOrThrow()
        advanceUntilIdle()
        vm.assignCustomerToSale(customer)
        wire.forbidden = true
        assertTrue(repo.refreshSuppliers().isFailure)
        assertTrue(repo.refreshCustomers().isFailure)
        advanceUntilIdle()
        wire.forbidden = false
        wire.omitted = true
        repo.refreshCustomers().getOrThrow()
        repo.refreshSuppliers().getOrThrow()
        advanceUntilIdle()
        val count = wire.details
        vm.assignCustomerToSale(customer)
        vm.selectCustomerForDetail(customer)
        vm.openPaymentCollectionForCustomer(customer)
        vm.selectSupplierForDetail(vendor)
        advanceUntilIdle()
        val state = vm.uiState.value
        assertEquals(partyId, state.selectedCustomerId)
        assertTrue(state.needsCustomerDecision)
        assertEquals(null, state.selectedCustomerForDetail)
        assertEquals(null, state.selectedSupplierForDetail)
        assertFalse(state.isPaymentCollectionDialogOpen)
        assertEquals(count, wire.details)
        vm.searchCustomers("Nour")
        vm.searchSuppliers("Nour")
        advanceUntilIdle()
        vm.assignCustomerToSale(vm.uiState.value.customerSearchResults!!.single())
        vm.selectSupplierForDetail(vm.uiState.value.supplierSearchResults!!.single())
        advanceUntilIdle()
        assertEquals(partyId, vm.uiState.value.selectedCustomer?.id)
        assertEquals(partyId, vm.uiState.value.selectedSupplierForDetail?.id)
    }

    @Test
    fun deniedCustomerSearchRetiresTheLoadedDirectoryAndSelection() = revokedPartySearch(false)

    @Test
    fun deniedSupplierSearchRetiresOnlyTheSupplierDirectory() = revokedPartySearch(true)

    private fun revokedPartySearch(supplier: Boolean) = runTest(testDispatcher) {
        val id = "01JMBCST000000000000008500"
        var deny = false
        val transport = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                val kind = request.path.substringAfterLast('/')
                if (kind != "customers" && kind != "suppliers") return TransportResponse(404, emptyMap(), "{}")
                if (deny && (kind == "suppliers") == supplier) return TransportResponse(403, emptyMap(),
                    """{"error":{"code":"FORBIDDEN","message":"Directory access unavailable"}}""")
                val row = """{"id":"$id","name":"Nour","code":"A10","phone":null,"is_walk_in":false}"""
                return TransportResponse(200, emptyMap(),
                    """{"company_id":"${companyId.value}","generated_at":"2026-11-22T10:00:00Z","$kind":[$row],"has_more":false,"next_cursor":null}""")
            }
        }
        val repo = partyRepository(transport)
        repo.refreshCustomers().getOrThrow()
        repo.refreshSuppliers().getOrThrow()
        val vm = TraderViewModel(repo)
        advanceUntilIdle()
        val customer = vm.uiState.value.customers.single()
        val vendor = vm.uiState.value.suppliers.single()
        if (supplier) vm.selectSupplierForDetail(vendor) else {
            vm.assignCustomerToSale(customer)
            vm.selectCustomerForDetail(customer)
        }
        advanceUntilIdle()
        vm.navigateTo(TraderScreen.USER_PROFILE)
        val detail = if (supplier) TraderScreen.SUPPLIER_DETAIL else TraderScreen.CUSTOMER_DETAIL
        assertTrue(detail in vm.uiState.value.screenHistory)
        deny = true
        fun search(term: String) = if (supplier) vm.searchSuppliers(term) else vm.searchCustomers(term)
        search("Nour")
        advanceUntilIdle()
        assertNotNull(if (supplier) vm.uiState.value.supplierSearchError else vm.uiState.value.customerSearchError)
        search("")
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isScopeInvalidated)
        assertFalse(detail in vm.uiState.value.screenHistory)
        vm.navigateBack()
        assertFalse(vm.uiState.value.currentScreen == detail)
        if (supplier) {
            assertTrue(repo.getSuppliers().isEmpty())
            assertTrue(vm.uiState.value.suppliers.isEmpty())
            vm.selectSupplierForDetail(vendor)
            assertEquals(null, vm.uiState.value.selectedSupplierForDetail)
            assertEquals(customer, vm.uiState.value.customers.single())
        } else {
            assertTrue(repo.getCustomers().isEmpty())
            assertTrue(vm.uiState.value.customers.isEmpty())
            vm.assignCustomerToSale(customer)
            assertEquals(null, vm.uiState.value.selectedCustomer)
            assertTrue(vm.uiState.value.needsCustomerDecision)
            assertEquals(vendor, vm.uiState.value.suppliers.single())
        }
        deny = false
        if (supplier) repo.refreshSuppliers().getOrThrow() else repo.refreshCustomers().getOrThrow()
        advanceUntilIdle()
        assertEquals(id, vm.uiState.value.suppliers.single().id)
        assertEquals(id, vm.uiState.value.customers.single().id)
    }

    @Test
    fun walkInFromSearchRemainsWalkInWhenItsUncachedDetailOmitsTheFlag() =
        verifyWalkIn("01JMB000000000000000000005")

    @Test
    fun newlyDesignatedWalkInOutsideThePageIsNotEligibleForCreditAfterDetail() =
        verifyWalkIn("01JMB000000000000000000078")

    @Test
    fun detailCanMarkAPreviouslyOrdinaryCustomerAsWalkIn() =
        verifyWalkIn("01JMB000000000000000000082", designatedOnDetail = true)

    @Test
    fun latestDetailMarksAnAlreadyCachedCustomerAsWalkIn() =
        verifyWalkIn("01JMB000000000000000000086", designatedOnDetail = true, preload = true)

    private fun verifyWalkIn(walkIn: String, designatedOnDetail: Boolean = false, preload: Boolean = false) = runTest(testDispatcher) {
        val repo = partyRepository(object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                val data = if (request.path.endsWith("/customers")) {
                    """{"company_id":"${companyId.value}","generated_at":"2026-11-22T10:00:00Z","customers":[{"id":"$walkIn","name":"Cash","phone":null,"code":null,"is_walk_in":${!designatedOnDetail}}],"has_more":false,"next_cursor":null}"""
                } else {
                    val marker = if (designatedOnDetail) ""","is_walk_in":true""" else ""
                    """{"id":"$walkIn","name":"Cash","phone":null,"currency":"ILS","balance":"0.00"$marker}"""
                }
                return TransportResponse(200, emptyMap(), data)
            }
        })
        if (preload) {
            repo.refreshCustomers().getOrThrow()
            assertFalse(repo.getCustomers().single().isWalkIn)
        }
        val vm = TraderViewModel(repo)
        vm.searchCustomers("Cash")
        advanceUntilIdle()
        val row = vm.uiState.value.customerSearchResults!!.single()
        assertEquals(!designatedOnDetail, row.isWalkIn)
        vm.assignCustomerToSale(row)
        advanceUntilIdle()
        assertTrue(repo.getCustomers().single().isWalkIn)
        assertTrue(vm.uiState.value.selectedCustomer!!.isWalkIn)
    }

    private fun ProductCatalogItem.toJsonString(): String =
        """{"id":"${id.value}","sku":"$sku","barcode":${if (barcode != null) "\"$barcode\"" else "null"},"name":"$name","unit_price":${if (unitPrice != null) "\"${unitPrice.lexeme}\"" else "null"},"tax_rate":${if (taxRate != null) "\"${taxRate.lexeme}\"" else "null"},"tax_rate_id":${if (taxRateId != null) "\"${taxRateId.value}\"" else "null"},"is_tracked":$isTracked,"available_quantity":"${availableQuantity.lexeme}","base_unit":{"id":"${baseUnit.id.value}","code":"${baseUnit.code}","name":"${baseUnit.name}"},"default_unit":{"unit_id":"${defaultUnit.unitId.value}","product_unit_id":"${defaultUnit.productUnitId.value}","conversion_to_base":"${defaultUnit.conversionToBase.lexeme}","sale_price":${if (defaultUnit.salePrice != null) "\"${defaultUnit.salePrice.lexeme}\"" else "null"}},"units":[{
            "product_unit_id":"${defaultUnit.productUnitId.value}","unit_id":"${defaultUnit.unitId.value}",
            "code":"${baseUnit.code}","name":"${baseUnit.name}","conversion_to_base":"${defaultUnit.conversionToBase.lexeme}",
            "is_base":true,"is_default_sale":true,"sale_price":"${defaultUnit.salePrice?.lexeme}"
        }]}"""

    private fun CustomerDirectoryItem.toJsonString(): String =
        """{"id":"${id.value}","code":${if (code != null) "\"$code\"" else "null"},"name":"$name","phone":${if (phone != null) "\"$phone\"" else "null"},"is_walk_in":$isWalkIn}"""
}
