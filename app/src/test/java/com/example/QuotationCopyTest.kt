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
        return openQuotation()
    }

    private fun openQuotation(): String {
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
        var detailStatus = 200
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
                "customers" -> """{"company_id":"${company.value}","generated_at":"2026-11-28T10:00:00Z",
                    "customers":[],"has_more":false,"next_cursor":null}"""
                "customers/${customer.id}" -> {
                    if (detailStatus != 200) return TransportResponse(detailStatus, body = "{}")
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
                        "foreignActor" -> boot.toString().replace(actor.value, customer.id).replace("customers.view", "removed")
                        "foreignCompany" -> boot.toString().replace(company.value, customer.id).replace("customers.view", "removed")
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
                "inventory.stock.view", "customer", "product", "unit", "code")) {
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

        // A definitive directory denial ends this review. It cannot be retried in place.
        reset()
        shop.problem = "customers.view"
        tap()
        assertClosed()
    }

    private fun assertClosed() {
        assertEquals("unchanged", copied())
        compose.onNodeWithTag("quotation_preview_text").assertDoesNotExist()
        compose.onNodeWithTag("copy_quotation_button").assertDoesNotExist()
    }

    @Test fun customerDetailForbiddenRetiresEnglishReview() = deniedReview(AppLanguage.EN, 403)
    @Test fun customerDetailForbiddenRetiresArabicReview() = deniedReview(AppLanguage.AR, 403)
    @Test fun customerDetailUnauthorizedRetiresArabicReview() = deniedReview(AppLanguage.AR, 401)
    @Test fun missingCustomerGrantAtBootstrapRetiresArabicReview() = deniedReview(AppLanguage.AR, 200)

    private fun deniedReview(lang: AppLanguage, detailStatus: Int) = Shop(bilingual = true).use { shop ->
        shop.vm.setLanguage(lang)
        val reviewed = review(shop.vm)
        assertTrue(reviewed.contains(lang.tr("موجه إلى: طارق", "Prepared for: Tariq")))
        val before = shop.vm.uiState.value
        val id = requireNotNull(before.selectedCustomerId)
        val start = shop.calls.size
        shop.detailStatus = detailStatus
        if (detailStatus == 200) shop.problem = "customers.view"
        tap()
        val reads = shop.calls.drop(start)
        assertTrue("customers/$id" in reads)
        assertEquals(if (detailStatus == 200) "bootstrap" else "customers/$id", reads.last())
        assertClosed()
        val denied = shop.vm.uiState.value
        assertEquals(before.basket, denied.basket)
        assertEquals(id, denied.selectedCustomerId)
        assertTrue(denied.needsCustomerDecision)
        assertEquals("", shop.vm.formatQuotationShareText())
        assertTrue(shop.repo.customerDirectoryAccess.value.denied)
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("open_quotation_preview_button"))
        compose.onNodeWithTag("open_quotation_preview_button").assertIsNotEnabled()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("sale_customer_review_required"))
        for (name in listOf("Tariq", "طارق")) {
            compose.onAllNodesWithText(name, substring = true, useUnmergedTree = true).assertCountEquals(0)
        }

        shop.detailStatus = 200
        shop.problem = ""
        kotlinx.coroutines.runBlocking { shop.repo.getCustomerDetail(id).getOrThrow() }
        compose.waitForIdle()
        assertEquals(id, shop.vm.uiState.value.selectedCustomer?.id)
        assertClosed()
        val fresh = openQuotation()
        assertTrue(fresh.contains(lang.tr("موجه إلى: طارق", "Prepared for: Tariq")))
        tap()
        assertEquals(fresh, copied())
    }

    @Test fun deniedEnglishDraftAndReplaceDialogUseOnlyCurrentDirectoryNames() = heldDraft(AppLanguage.EN)
    @Test fun deniedArabicDraftAndReplaceDialogUseOnlyCurrentDirectoryNames() = heldDraft(AppLanguage.AR)

    private fun heldDraft(lang: AppLanguage) = Shop(bilingual = true).use { shop ->
        val vm = shop.vm
        vm.setLanguage(lang)
        val before = vm.uiState.value
        val customer = requireNotNull(before.selectedCustomer)
        assertTrue(vm.saveCurrentBasketAsDraft())
        val draft = vm.uiState.value.savedDrafts.single()
        vm.addProductToBasket(before.basket.single().product)
        vm.assignCustomerToSale(customer)
        review(vm)
        shop.detailStatus = 403
        tap()
        assertClosed()
        val toggle = "toggle_saved_drafts_button"
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag(toggle))
        compose.onNodeWithTag(toggle).performClick()
        val resume = "resume_draft_${draft.id}"
        compose.onNodeWithTag(resume).performScrollTo()
        val fallback = lang.tr("مسودة بيع — الزبون غير متاح", "Sale draft — Customer unavailable")
        compose.onNodeWithText(fallback).assertExists()
        compose.onNodeWithTag(resume).performClick()
        compose.onNodeWithTag("confirm_replace_basket_dialog").assertExists()
        compose.onNodeWithText(lang.tr("بمسودة «$fallback»", "replaced with \"$fallback\""), substring = true).assertExists()
        for (name in listOf("Tariq", "طارق")) {
            compose.onAllNodesWithText(name, substring = true, useUnmergedTree = true).assertCountEquals(0)
        }
        assertEquals(draft, vm.uiState.value.savedDrafts.single())
        assertEquals(customer.id, vm.uiState.value.selectedCustomerId)
        assertTrue(vm.uiState.value.needsCustomerDecision)

        // The still-open dialog must follow the reauthorized row, even after a rename.
        shop.detailStatus = 200
        shop.problem = lang.tr("arabicName", "customer")
        kotlinx.coroutines.runBlocking { shop.repo.getCustomerDetail(customer.id).getOrThrow() }
        compose.waitForIdle()
        val renamed = lang.tr("مسودة: تغيّر الاسم", "Draft: New name")
        compose.onNodeWithText(lang.tr("بمسودة «$renamed»", "replaced with \"$renamed\""), substring = true).assertExists()
        compose.onNodeWithTag("cancel_replace_basket_button").performClick()
        compose.onNodeWithText(renamed).assertExists()
        assertEquals(draft, vm.uiState.value.savedDrafts.single())
    }

    @Test fun emptyBasketRedactsLinkedCustomTitleUntilThatRowReturns() = Shop(bilingual = true).use { shop ->
        val vm = shop.vm
        val id = requireNotNull(vm.uiState.value.selectedCustomerId)
        val title = "Tariq pickup"
        assertTrue(vm.saveCurrentBasketAsDraft(title))
        val draft = vm.uiState.value.savedDrafts.single()
        vm.navigateTo(TraderScreen.INVOICE_REVIEW)
        compose.setContent { SmallTraderApp(vm) }
        compose.onNodeWithText(title).assertExists()
        shop.detailStatus = 403
        kotlinx.coroutines.runBlocking { assertTrue(shop.repo.getCustomerDetail(id).isFailure) }
        compose.waitForIdle()
        compose.onNodeWithText(title).assertDoesNotExist()
        compose.onNodeWithText("Sale draft — Customer unavailable").assertExists()
        kotlinx.coroutines.runBlocking { shop.repo.refreshCustomers().getOrThrow() }
        compose.waitForIdle()
        compose.onNodeWithText(title).assertDoesNotExist()
        assertEquals(draft, vm.uiState.value.savedDrafts.single())
        shop.detailStatus = 200
        kotlinx.coroutines.runBlocking { shop.repo.getCustomerDetail(id).getOrThrow() }
        compose.waitForIdle()
        compose.onNodeWithText(title).assertExists()
        assertEquals(draft, vm.uiState.value.savedDrafts.single())
    }

    @Test fun englishWalkInIsCurrentOnlyAfterExplicitChoice() = walkInChoice(AppLanguage.EN)
    @Test fun arabicWalkInIsCurrentOnlyAfterExplicitChoice() = walkInChoice(AppLanguage.AR)

    private fun walkInChoice(lang: AppLanguage) = Shop(bilingual = true).use { shop ->
        val vm = shop.vm
        vm.setLanguage(lang)
        review(vm)
        val before = vm.uiState.value
        shop.detailStatus = 403
        tap()
        assertClosed()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("sale_customer_review_required"))
        compose.onNodeWithTag("proceed_to_cash_payment_button").assertIsNotEnabled()
        compose.onNodeWithText(lang.tr("اختيار زبون", "Choose a customer")).performClick()
        val walkIn = "picker_walk_in_option"
        val current = lang.tr("الحالي", "Current")
        compose.onNodeWithTag(walkIn).assertExists()
        compose.onNodeWithText(current, useUnmergedTree = true).assertDoesNotExist()
        assertEquals(before.selectedCustomerId, vm.uiState.value.selectedCustomerId)
        assertTrue(vm.uiState.value.needsCustomerDecision)
        compose.onNodeWithTag(walkIn).performClick()
        compose.waitForIdle()
        assertNull(vm.uiState.value.selectedCustomerId)
        assertFalse(vm.uiState.value.needsCustomerDecision)
        assertEquals(before.basket, vm.uiState.value.basket)
        compose.onNodeWithTag("select_customer_button").performClick()
        compose.onNodeWithText(current, useUnmergedTree = true).assertExists()
        assertNull(vm.uiState.value.selectedCustomerId)
    }

    @Test fun samePartyCanRetryAfterTransientCustomerReadFailure() = Shop().use { shop ->
        val reviewed = review(shop.vm)
        val start = shop.calls.size
        shop.detailStatus = 503
        tap()
        assertTrue(shop.calls.drop(start).any { it.startsWith("customers/") })
        assertEquals("unchanged", copied())
        compose.onNodeWithTag("quotation_preview_text").assertTextEquals(reviewed)
        shop.detailStatus = 200
        tap()
        assertEquals(reviewed, copied())
    }

    @Test fun missingDirectoryRowRetiresReviewWithoutChangingTheSale() = Shop().use { shop ->
        review(shop.vm)
        val before = shop.vm.uiState.value
        assertNotNull(before.selectedCustomer)
        kotlinx.coroutines.runBlocking { shop.repo.refreshCustomers().getOrThrow() }
        compose.waitForIdle()
        val after = shop.vm.uiState.value
        assertEquals(before.basket, after.basket)
        assertEquals(before.selectedCustomerId, after.selectedCustomerId)
        assertTrue(after.needsCustomerDecision)
        assertFalse(shop.repo.customerDirectoryAccess.value.denied)
        assertClosed()
    }

    @Test fun regrantBeforeTheNextFrameCannotRestoreAReviewedName() = Shop().use { shop ->
        review(shop.vm)
        val id = requireNotNull(shop.vm.uiState.value.selectedCustomerId)
        compose.runOnIdle {
            kotlinx.coroutines.runBlocking {
                shop.detailStatus = 403
                assertTrue(shop.repo.getCustomerDetail(id).isFailure)
                shop.detailStatus = 200
                shop.repo.getCustomerDetail(id).getOrThrow()
            }
        }
        compose.waitForIdle()
        assertEquals(id, shop.vm.uiState.value.selectedCustomer?.id)
        assertClosed()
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

    @Test fun englishWalkInCopyRetiresRevokedDirectoryOnce() = walkInRevocation(AppLanguage.EN)
    @Test fun arabicWalkInCopyRetiresRevokedDirectoryOnce() = walkInRevocation(AppLanguage.AR)

    private fun walkInRevocation(lang: AppLanguage) = Shop(bilingual = true).use { shop ->
        val vm = shop.vm
        vm.setLanguage(lang)
        val product = vm.uiState.value.basket.single().product
        val id = requireNotNull(vm.uiState.value.selectedCustomerId)
        val party = kotlinx.coroutines.runBlocking { shop.repo.getCustomerDetail(id).getOrThrow() }
        val custom = lang.tr("استلام طارق", "Tariq pickup")
        val unlinked = lang.tr("توصيل", "Delivery")
        assertTrue(vm.saveCurrentBasketAsDraft())
        val automatic = vm.uiState.value.savedDrafts.single()
        vm.addProductToBasket(product)
        vm.assignCustomerToSale(party)
        assertTrue(vm.saveCurrentBasketAsDraft(custom))
        vm.addProductToBasket(product)
        assertTrue(vm.saveCurrentBasketAsDraft(unlinked))
        vm.addProductToBasket(product)
        review(vm)
        val before = vm.uiState.value
        assertNull(before.selectedCustomerId)
        assertEquals(id, before.customers.single().id)
        val start = shop.calls.size
        shop.problem = "customers.view"
        tap()
        val denied = shop.repo.customerDirectoryAccess.value
        assertTrue(denied.denied)
        assertEquals(before.customerDirectoryRevision + 1, denied.revision)
        assertTrue(shop.repo.getCustomers().isEmpty())
        assertTrue(vm.uiState.value.customers.isEmpty())
        assertClosed()

        // Reopening is sufficient for an unlinked quotation. No directory read or regrant needed.
        val fresh = openQuotation()
        assertTrue(fresh.contains(lang.tr("موجه إلى: زبون كريم", "Prepared for: Valued Customer")))
        tap()
        assertEquals(fresh, copied())
        assertEquals(denied, shop.repo.customerDirectoryAccess.value)
        assertEquals(2, shop.calls.drop(start).count { it == "bootstrap" })
        assertFalse(shop.calls.drop(start).any { it.startsWith("customers") })
        compose.onNodeWithText(lang.tr("إغلاق", "Close")).performClick()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("select_customer_button"))
        compose.onNodeWithTag("select_customer_button").performClick()
        compose.onNodeWithTag("customer_option_$id").assertDoesNotExist()
        compose.onNodeWithTag("picker_walk_in_option").performClick()

        val toggle = "toggle_saved_drafts_button"
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag(toggle))
        compose.onNodeWithTag(toggle).performClick()
        val resume = "resume_draft_${automatic.id}"
        compose.onNodeWithTag(resume).performScrollTo()
        val fallback = lang.tr("مسودة بيع — الزبون غير متاح", "Sale draft — Customer unavailable")
        compose.onAllNodesWithText(fallback).assertCountEquals(2)
        compose.onNodeWithText(unlinked).assertExists()
        compose.onNodeWithTag(resume).performClick()
        compose.onNodeWithText(lang.tr("بمسودة «$fallback»", "replaced with \"$fallback\""), substring = true).assertExists()
        for (name in listOf("Tariq", "طارق")) {
            compose.onAllNodesWithText(name, substring = true, useUnmergedTree = true).assertCountEquals(0)
        }
        compose.onNodeWithTag("cancel_replace_basket_button").performClick()
        shop.problem = lang.tr("arabicName", "customer")
        kotlinx.coroutines.runBlocking { shop.repo.getCustomerDetail(id).getOrThrow() }
        compose.waitForIdle()
        compose.onNodeWithText(lang.tr("مسودة: تغيّر الاسم", "Draft: New name")).assertExists()
        compose.onNodeWithText(custom).assertExists()
        assertEquals(before.basket, vm.uiState.value.basket)
        assertEquals(before.savedDrafts, vm.uiState.value.savedDrafts)
        assertNull(vm.uiState.value.selectedCustomerId)
    }

    @Test fun foreignOrLateWalkInBootstrapCannotRetireCurrentDirectory() = Shop(bilingual = true).use { shop ->
        val vm = shop.vm
        val id = requireNotNull(vm.uiState.value.selectedCustomerId)
        kotlinx.coroutines.runBlocking { shop.repo.getCustomerDetail(id).getOrThrow() }
        vm.assignCustomerToSale(null)
        val original = shop.repo.customerDirectoryAccess.value
        val text = review(vm)
        for (problem in listOf("foreignActor", "foreignCompany", "failure")) {
            shop.problem = problem
            tap()
            assertEquals("unchanged", copied())
            assertEquals(original, shop.repo.customerDirectoryAccess.value)
            compose.onNodeWithTag("quotation_preview_text").assertTextEquals(text)
        }
        shop.problem = "customers.view"
        shop.duringRead = {
            kotlinx.coroutines.runBlocking {
                shop.detailStatus = 403
                assertTrue(shop.repo.getCustomerDetail(id).isFailure)
                shop.detailStatus = 200
                shop.repo.getCustomerDetail(id).getOrThrow()
            }
        }
        tap()
        assertClosed()
        assertEquals(original.revision + 1, shop.repo.customerDirectoryAccess.value.revision)
        assertFalse(shop.repo.customerDirectoryAccess.value.denied)
        assertEquals(id, shop.repo.getCustomers().single().id)
    }

    @Test fun walkInNeedsNoCustomerReadOrPostingGrant() = Shop(linked = false).use { shop ->
        val reviewed = review(shop.vm)
        val access = shop.repo.customerDirectoryAccess.value
        tap()
        assertEquals(reviewed, copied())
        assertEquals(access, shop.repo.customerDirectoryAccess.value)
        assertTrue("bootstrap" in shop.calls)
        assertFalse(shop.calls.any { it.startsWith("customers") })
    }

    @Test fun pilotResumeRetiresQuotationEvenWhenTheLeaseSummaryIsUnchanged() = Shop().use { shop ->
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this)
        }
        val vm = shop.vm
        compose.runOnUiThread {
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
            vm.setOfflineSalesCapabilityEnabled(true)
        }
        review(vm, owner)
        val before = vm.uiState.value
        assertTrue(before.isOfflineSalesCapabilityEnabled)
        assertFalse(before.checkingOfflineTender)
        assertNotNull(before.offlineQueue)
        compose.runOnIdle {
            owner.lifecycle.currentState = Lifecycle.State.STARTED
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
            // Same refresh as the configured pilot's second ON_RESUME, without a pilot build.
            vm.refreshOfflineLeaseState()
        }
        compose.waitForIdle()
        val after = vm.uiState.value
        assertNotSame(before, after)
        assertFalse(after.checkingOfflineTender)
        assertEquals(before.offlineQueue?.sales, after.offlineQueue?.sales)
        assertEquals(before.basket, after.basket)
        assertClosed()
        val text = openQuotation()
        assertTrue(text.contains("Prepared for: Tariq"))
        tap()
        assertEquals(text, copied())
    }

    @Test fun quotationOpenedDuringPilotRefreshRetiresWhenTheReadCompletes() = Shop().use { shop ->
        val vm = shop.vm
        compose.runOnUiThread {
            shop.hold = true
            vm.setOfflineSalesCapabilityEnabled(true)
        }
        review(vm)
        assertTrue(vm.uiState.value.checkingOfflineTender)
        compose.runOnIdle {
            shop.hold = false
            while (shop.pending.isNotEmpty()) shop.pending.removeFirst().run()
        }
        compose.waitForIdle()
        assertFalse(vm.uiState.value.checkingOfflineTender)
        assertClosed()
        val text = openQuotation()
        assertTrue(text.contains("Prepared for: Tariq"))
        tap()
        assertEquals(text, copied())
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
