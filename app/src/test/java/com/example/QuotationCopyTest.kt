package com.example

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.CurrentAuthScope
import com.example.data.ProductionTraderRepository
import com.example.data.mobile.client.MobileMerchantApiClient
import com.example.data.mobile.contract.ClientUuid
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.outbox.OutboxTestFixtures
import com.example.data.mobile.readclient.HttpMethod
import com.example.data.mobile.readclient.ReadClientTransport
import com.example.data.mobile.readclient.TransportRequest
import com.example.data.mobile.readclient.TransportResponse
import com.example.model.*
import com.example.viewmodel.TraderViewModel
import java.math.BigDecimal
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class QuotationCopyTest {
    @get:Rule val compose = createComposeRule()
    private val clipboard get() = RuntimeEnvironment.getApplication().getSystemService(ClipboardManager::class.java)!!
    private fun reset() = clipboard.setPrimaryClip(ClipData.newPlainText("test", "unchanged"))
    private fun copied() = clipboard.primaryClip!!.getItemAt(0).text.toString()
    private fun tap() {
        compose.onNodeWithTag("copy_quotation_button").performClick()
        compose.waitForIdle()
    }

    private fun review(vm: TraderViewModel, owner: LifecycleOwner? = null): String {
        vm.navigateTo(TraderScreen.INVOICE_REVIEW)
        compose.setContent {
            if (owner == null) SmallTraderApp(vm)
            else CompositionLocalProvider(LocalLifecycleOwner provides owner) { SmallTraderApp(vm) }
        }
        val open = "open_quotation_preview_button"
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag(open))
        compose.onNodeWithTag(open).performClick()
        reset()
        return compose.onNodeWithTag("quotation_preview_text")
            .fetchSemanticsNode().config[SemanticsProperties.Text].single().text
    }

    private class Shop(linked: Boolean = true, private val bilingual: Boolean = false) : ReadClientTransport, AutoCloseable {
        private fun golden(name: String) = JSONObject(
            OutboxTestFixtures.locateFixturesDir().resolve("golden-$name.json").readText()
        )
        private val product = golden("product-lookup").apply {
            val row = getJSONArray("products").getJSONObject(0)
            put("products", JSONArray().put(row))
            getJSONObject("lookup_context").put("requested_ids", JSONArray().put(row.getString("id")))
        }
        private val grants = if (linked) setOf("sales.invoice.create", "inventory.stock.view", "customers.view")
            else setOf("sales.invoice.create", "inventory.product.manage")
        private val boot = golden("bootstrap").apply {
            put("company_name", "Test Company")
            put("walk_in_customer_id", "01JMB000000000000000000005")
            getJSONObject("staff").put("permissions", JSONArray(grants.toList()))
        }
        private val company = ServerUlid(boot.getString("company_id"))
        private val actor = ServerUlid(boot.getJSONObject("staff").getString("id"))
        private val device = ClientUuid("3fa85f64-5717-4562-b3fc-2c963f66afa6")
        var scope = CurrentAuthScope(company, actor, device, "test-token", 1L, 100L)
        var now = 99L
        var problem = ""
        var duringRead = {}
        val calls = mutableListOf<String>()
        var hold = false
        val pending = ArrayDeque<Runnable>()
        val repo = ProductionTraderRepository.forTesting(
            MobileMerchantApiClient(this, "https://shop.example") { scope.token }, company, actor, device,
            warehouseId = ServerUlid(boot.getJSONObject("default_warehouse").getString("id")),
            permissions = grants, authScopeProvider = { scope },
            ioDispatcher = object : CoroutineDispatcher() {
                override fun dispatch(context: CoroutineContext, block: Runnable) {
                    if (hold) pending.addLast(block) else block.run()
                }
            }
        ).also { it.clock = { now } }
        val vm = TraderViewModel(repo, AppLanguage.EN)
        private val customer = Customer(
            "01JCV8X9M5T2V3V4W5X6Y7Z890", if (bilingual) "طارق" else "Tariq", "Tariq",
            isDetailLoaded = bilingual
        )
        init {
            val row = product.getJSONArray("products").getJSONObject(0)
            vm.addProductToBasket(Product(
                id = row.getString("id"), nameAr = row.getString("name"), nameEn = row.getString("name"),
                barcode = "", category = ProductCategory.ALL, priceExact = BigDecimal("25"),
                unitAr = "Bottle", unitEn = "BTL", stockCount = 42, accentHex = 0L,
                productUnitId = row.getJSONObject("default_unit").getString("product_unit_id"),
                taxRateExact = BigDecimal.ZERO, saleCurrencyMinorUnits = 2
            ))
            if (linked) vm.assignCustomerToSale(customer)
        }

        override fun execute(request: TransportRequest): TransportResponse {
            assertEquals(HttpMethod.GET, request.method)
            assertEquals("Bearer test-token", request.headers["Authorization"])
            assertTrue(request.path.startsWith("/api/mobile/v1/companies/${company.value}/"))
            val path = request.path.substringAfter("/${company.value}/")
            calls += path
            val body = when (path) {
                "products" -> when (problem) {
                    "product" -> product.toString().replace("Extra Virgin", "Other")
                    "unit" -> product.toString().replace("Bottle", "Jar")
                    "code" -> product.toString().replace("BTL", "JAR")
                    else -> product.toString()
                }
                "customers/${customer.id}" -> {
                    val name = if (problem == "customer") "New name" else "Tariq"
                    val nameAr = if (problem == "arabicName") "تغيّر الاسم" else if (bilingual) "طارق" else name
                    """{"id":"${customer.id}","name":"$name","name_ar":"$nameAr","name_en":"$name",
                        "status":"active","is_walk_in":false,"currency":"ILS"}"""
                }
                "settings/business" -> """{"company_id":"${company.value}","phone":"","city_en":"","city_ar":"","default_currency":"ILS","default_currency_minor_units":2}"""
                "bootstrap" -> {
                    duringRead()
                    when (problem) {
                        "revoked" -> return TransportResponse(401, body = "{}")
                        "forbidden" -> return TransportResponse(403, body = "{}")
                        "failure" -> return TransportResponse(503, body = "{}")
                        "actor" -> boot.toString().replace(actor.value, customer.id)
                        "company" -> boot.toString().replace(company.value, customer.id)
                        "shop" -> boot.toString().replace("Test Company", "New owner")
                        in grants -> boot.toString().replace(problem, "removed")
                        else -> boot.toString()
                    }
                }
                else -> error("Unexpected read")
            }
            return TransportResponse(200, body = body)
        }

        override fun close() = repo.close()
    }

    @Test fun liveCopyRechecksEveryTapAndRetriesWithTheReviewedText() = Shop().use { shop ->
        val reviewed = review(shop.vm)
        assertTrue(reviewed.contains("Non-Posting") && reviewed.contains("Tariq"))
        val draft = shop.vm.uiState.value.basket
        tap()
        assertEquals(reviewed, copied())
        for (issue in listOf("revoked", "forbidden", "failure", "actor", "company", "shop", "sales.invoice.create",
                "customers.view", "inventory.stock.view", "customer", "product", "unit", "code")) {
            reset()
            shop.problem = issue
            tap()
            assertEquals(issue, "unchanged", copied())
        }
        shop.problem = ""
        tap()
        assertEquals(reviewed, copied())
        assertEquals(draft, shop.vm.uiState.value.basket)
        assertTrue(shop.calls.count { it == "bootstrap" } >= 2)
    }

    @Test fun directoryDisplayNameAndLocalizedDetailAreVerifiedAgainstTheirOwnFields() =
        Shop(bilingual = true).use { shop ->
            val state = shop.vm.uiState.value
            val detail = requireNotNull(state.selectedCustomer)
            val directory = detail.copy(nameAr = "Tariq", nameEn = "Tariq", isDetailLoaded = false)
            fun verify(customer: Customer, lang: AppLanguage) = kotlinx.coroutines.runBlocking {
                shop.repo.verifyQuotation(shop.scope, state.basket, customer, lang)
            }
            for (lang in listOf(AppLanguage.AR, AppLanguage.EN)) {
                assertTrue(verify(directory, lang))
                assertTrue(verify(detail, lang))
            }
            shop.problem = "arabicName"
            assertFalse(verify(detail, AppLanguage.AR))
            shop.problem = "customer"
            assertFalse(verify(directory, AppLanguage.EN))
            assertFalse(verify(detail, AppLanguage.EN))
        }

    @Test fun arabicLiveQuotationChecksTheReviewedDetailNameAndUnit() = Shop(bilingual = true).use { shop ->
        shop.vm.setLanguage(AppLanguage.AR)
        val reviewed = review(shop.vm)
        assertTrue(reviewed.contains("طارق"))
        tap()
        assertEquals(reviewed, copied())
        for (problem in listOf("arabicName", "unit", "code")) {
            reset()
            shop.problem = problem
            tap()
            assertEquals(problem, "unchanged", copied())
        }
    }

    @Test fun offlineOrExpiredCannotCopyWithoutARead() = Shop().use { shop ->
        review(shop.vm)
        val beforeCopy = shop.calls.toList() // Selection may have read the linked customer.
        shop.repo.isNetworkOffline = true
        tap()
        assertEquals("unchanged", copied())
        shop.repo.isNetworkOffline = false
        shop.now = 100L
        tap()
        assertEquals("unchanged", copied())
        assertEquals(beforeCopy, shop.calls)
    }

    @Test fun expirySessionReplacementAndDraftEditDuringVerificationDenyHandoff() = Shop().use { shop ->
        review(shop.vm)
        shop.duringRead = { shop.now = 100L }
        tap()
        assertEquals("unchanged", copied())
        shop.now = 99L
        val original = shop.scope
        shop.duringRead = { shop.scope = original.copy(generation = 2L) }
        tap()
        assertEquals("unchanged", copied())
        shop.scope = original
        val line = shop.vm.uiState.value.basket.single()
        shop.duringRead = { shop.vm.incrementBasketLine(line.lineId) }
        tap()
        assertEquals("unchanged", copied())
        assertEquals(line.quantity + BigDecimal.ONE, shop.vm.uiState.value.basket.single().quantity)
        shop.duringRead = {}
        tap()
        assertEquals("unchanged", copied())
    }

    @Test fun walkInNeedsNoCustomerReadOrPostingGrant() = Shop(linked = false).use { shop ->
        val reviewed = review(shop.vm)
        tap()
        assertEquals(reviewed, copied())
        assertTrue("bootstrap" in shop.calls)
        assertFalse(shop.calls.any { it.startsWith("customers") })
    }

    @Test fun pausingAndResumingDuringVerificationRequiresANewTap() = Shop().use { shop ->
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this)
        }
        compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        val reviewed = review(shop.vm, owner)
        shop.duringRead = {
            owner.lifecycle.currentState = Lifecycle.State.STARTED
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
        }
        tap()
        assertEquals("unchanged", copied())
        shop.duringRead = {}
        tap()
        assertEquals(reviewed, copied())
    }

    @Test fun closingWhileCheckingCancelsCopy() = Shop().use { shop ->
        review(shop.vm)
        shop.hold = true
        tap()
        compose.onNodeWithTag("copy_quotation_button").assertIsNotEnabled()
        compose.onNodeWithText("Close").performClick()
        compose.waitForIdle()
        shop.hold = false
        while (shop.pending.isNotEmpty()) shop.pending.removeFirst().run()
        compose.waitForIdle()
        assertEquals("unchanged", copied())
    }

    @Test fun arabicDemoKeepsTheReviewedNonPostingCopy() {
        val vm = TraderViewModel()
        vm.addProductToBasket(vm.uiState.value.products.first { it.id == "p_olive_oil" })
        val reviewed = review(vm)
        assertTrue(reviewed.contains("عرض سعر"))
        tap()
        assertEquals(reviewed, copied())
    }
}
