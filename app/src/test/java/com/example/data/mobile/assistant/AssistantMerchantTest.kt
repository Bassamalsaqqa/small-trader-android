package com.example.data.mobile.assistant

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.data.mobile.contract.CanonicalJsonSerializer as Canonical
import com.example.data.mobile.contract.StrictJsonParser
import com.example.data.mobile.readclient.*
import com.example.model.AppLanguage
import com.example.ui.assistant.AssistantScreen
import com.example.ui.assistant.Workspace
import com.example.ui.theme.SmallTraderTheme
import org.junit.Assert.*
import org.junit.Rule as TestRule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp")
class AssistantMerchantTest {
    @get:TestRule val compose = createComposeRule()
    private val sale = StrictJsonParser.parseObject(contractFile("v1/examples/sale.json"))
    private val enabled = sale.obj("enabled")
    private val commands = mutableListOf<Pair<String, Json>>()
    private val responses = ArrayDeque<Json>()
    private val headers = mutableListOf<Map<String, String>>()
    private val transport = object : ReadClientTransport {
        override fun execute(request: TransportRequest): TransportResponse {
            EndpointSecurity.validateMethodAndPath(request.method, request.path)
            val path = request.path.substringAfterLast('/')
            commands += path to StrictJsonParser.parseObject(checkNotNull(request.body))
            headers += request.headers
            val response = when {
                request.path.endsWith("/profiles/capabilities") -> profileExample("capabilities")
                request.path.endsWith("/workflows/capabilities") -> StrictJsonParser.parseObject(
                    contractFile("workflows/v1/examples.json")).rows("capabilities").first().obj("response")
                request.path.endsWith("/records/capabilities") -> recordExamples().rows("capabilities").first().obj("response")
                path == "capabilities" -> enabled
                else -> responses.removeFirst()
            }
            val start = if (request.path.endsWith("/records/revise")) "08:02:01" else "08:02:00"
            return TransportResponse(200, mapOf("Content-Type" to "application/json", "Cache-Control" to "no-store",
                "X-Assistant-Balance-Choices" to "1", "X-Assistant-Sale-Handoff" to "1",
                "X-Assistant-Shop-Date" to "2026-12-29", "X-Assistant-Started-At" to "2026-12-29T${start}Z", "X-Assistant-Time" to "2026-12-29T08:02:01Z"),
                Canonical.serialize(response))
        }
    }
    private val api = AssistantClient(transport, "https://example.invalid",
        enabled.obj("company").str("id"), enabled.obj("actor").str("id"), { "test" }, {})
    private val store = object : Recovery {
            override fun read(): Json? = null
            override fun replace(expected: Json?, next: Json?) = error("No approval authorized")
    }
    private val grants = setOf("ai.assistant.use", "customers.view", "reports.sales.view", "vendors.view",
        "vendors.statement.view", "reports.purchases.view", "purchasing.cost.view", "ai.sales.use", "sales.invoice.view",
        "sales.invoice.create", "sales.invoice.edit_draft", "sales.invoice.post", "sales.invoice.change_price")
    private var machine = AssistantSession(api, store, "ILS", true, elapsed = { 0L })

    private fun show(lang: AppLanguage) {
        machine.open()
        fun snapshot() = Workspace(actions = machine.actions, card = machine.card, prompt = machine.prompt, stale = machine.stale,
            profiles = machine.profiles, records = machine.recordState, balances = machine.balanceList, balanceCode = machine.balanceCode, canSwitch = machine.canSwitch)
        val state = mutableStateOf(snapshot())
        compose.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = lang.isRtl) {
                AssistantScreen(lang, "Shop", "Operator", state.value, { task ->
                    machine.task()
                    state.value = snapshot()
                }, close = {})
            }
        }
    }

    private fun type(text: String) = compose.onNode(hasSetTextAction()).performScrollTo().performTextReplacement(text)
    private fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().assertIsEnabled().performClick()

    // Keep contract identities and recompute the digest so semantic checks run on the amended fixture.
    private fun review(lang: AppLanguage, revision: Int, sourceUnit: String? = null): Json {
        val original = sale.obj(if (revision == 1) "prior" else "revised")
        val terms = original.obj("terms")
        val lines = terms.rows("lines")
        val paper = lines.first()
        val key = if (revision == 1) "offer" else "basis"
        val source = paper.obj(key).obj("source")
        val prior = source.properties.mapValues { it.value.plain() } + mapOf("source_number" to "INV-1032",
            "unit_label" to (sourceUnit ?: lang.tr("رزمة", "ream")))
        val updated = paper.properties.mapValues { it.value.plain() } + mapOf(
            "unit" to (paper.obj("unit").pick("id") + ("label" to lang.tr("رزمة", "ream"))),
            key to (paper.obj(key).properties.mapValues { it.value.plain() } + ("source" to prior)))
        val five = revision == 4
        val items = listOf(if (five) updated + mapOf("quantity" to "5", "line_total" to "120.00") else updated) +
            lines.drop(1).map { it.plain() }
        val amounts = when (revision) {
            3 -> mapOf("cash_received" to "80.50", "due" to "87.50")
            4 -> mapOf("cash_received" to "80.50", "total" to "192.00", "due" to "111.50")
            else -> emptyMap()
        }
        val body = terms.properties.mapValues { it.value.plain() } + amounts + mapOf("lines" to items,
            "customer" to (terms.obj("customer").pick("id") + ("label" to lang.tr("الندى", "Al Nada Books"))))
        val replacement = if (revision < 3) emptyMap() else mapOf("revision" to revision,
            "review_ref" to uuid(), "action_ref" to revision.toString().repeat(43),
            "changes" to if (five) listOf("quantity", "total", "due") else listOf("cash_received", "due"))
        return recordJson(original.properties.mapValues { it.value.plain() } + replacement +
            mapOf("terms" to body, "review_digest" to Canonical.computeDigest(body).value))
    }

    @Test fun newBuyerRequiresFreshSaleReview() = changeBuyer(AppLanguage.EN, RecordAction.Sale, 4)
    @Test fun newBuyerRequiresFreshQuoteReview() = changeBuyer(AppLanguage.AR, RecordAction.Quote, 8)

    private fun changeBuyer(lang: AppLanguage, action: RecordAction, index: Int) = with(lang) {
        machine = AssistantSession(api, store, "ILS", true, workflowsEnabled = true, recordsEnabled = true,
            recordStore = store, recordPricePermission = true, recordPermissions = grants)
        machine.records.discover()
        val original = recordExamples().rows("prepare")[index].obj("response")
        responses.add(original)
        val terms = original.obj("terms")
        machine.records.prepare(action, terms.obj("form"))
        val parent = checkNotNull(machine.recordState.card)
        val form = recordJson(terms.obj("form").properties + ("customer" to "C-002"))
        val changed = recordJson(terms.properties + mapOf("form" to form,
            "customer" to mapOf("id" to "01JSZX6QRP3T8X14AA00000099", "label" to "C-002")))
        val digest = Canonical.computeDigest(mapOf("action" to action.key, "terms" to changed)).value
        responses.add(recordJson(original.properties + mapOf("terms" to changed, "revision" to 2, "review_ref" to uuid(),
            "action_ref" to "2".repeat(43), "review_digest" to digest)))
        val view = mutableStateOf(machine.recordState)
        compose.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = lang.isRtl) {
                AssistantScreen(lang, "Shop", "Operator", Workspace(records = view.value), { task ->
                    machine.task()
                    view.value = machine.recordState
                }, close = {})
            }
        }
        tap(tr("تعديل", "Edit"))
        compose.onNodeWithText(tr("سعر الوحدة بالشيكل (اختياري)", "Unit price in ILS (optional)"))
            .performScrollTo().performTextReplacement("12.75")
        compose.onNodeWithText(tr("اسم الزبون أو رمزه", "Customer name or code"))
            .performScrollTo().performTextReplacement("C-002")
        tap(tr("تحضير للمراجعة", "Prepare for review"))
        assertEquals(form, commands.last().second.obj("form"))
        assertEquals(digest, checkNotNull(machine.recordState.card).str("review_digest"))
        assertThrows(IllegalStateException::class.java) { machine.records.save(parent) }
        assertEquals(listOf("capabilities", "prepare", "revise"), commands.map { it.first })
    }

    @Test fun editedSaleEnglish() = editedSale(AppLanguage.EN)
    @Test fun editedSaleArabic() = editedSale(AppLanguage.AR)

    private fun editedSale(lang: AppLanguage) = with(lang) {
        val request = tr("بيع للندى ٤ رزم ورق A4 و٣ دفاتر جامعية وعلبتين حبر أقلام. قبضت ١٠٠",
            "Sell 4 reams ST-301, 3 ST-302 and 2 ST-303 to Al Nada Books, ILS 100 cash received")
        if (isRtl) machine = handoffSession()
        for (revision in 1..4) responses.add(review(lang, revision))
        show(lang)
        type(request)
        tap(tr("إرسال", "Send"))
        assertEquals(request, commands.last().second.obj("input").str("text"))
        fun verify(total: String, due: String): Json {
            compose.onNodeWithText(tr("اعتماد البيع ", "Approve sale ") + "\u2066$total ILS\u2069").assertIsEnabled()
            compose.onNodeWithText(tr("المتبقي على الزبون ", "Customer owes ") + "\u2066$due ILS\u2069").assertIsDisplayed()
            return checkNotNull(machine.card)
        }
        val first = verify("172.00", "72.00")
        tap(tr("تصحيح الطلب", "Correct request"))
        type(tr("اعتمدها", "Approve it"))
        compose.onNodeWithText(tr("تجاهل التصحيح وارجع", "Discard the correction"), substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(tr("اعتماد البيع ", "Approve sale "), substring = true).assertIsNotEnabled()
        tap(tr("تجاهل التصحيح والعودة للمراجعة", "Discard correction and return to review"))
        assertSame(first, verify("172.00", "72.00"))
        compose.onNodeWithText("INV-1032", substring = true).performScrollTo().assertIsDisplayed()
        fun correct(text: String) {
            tap(tr("تصحيح الطلب", "Correct request"))
            type(text)
            compose.onNodeWithText(tr("اعتماد البيع ", "Approve sale "), substring = true).assertIsNotEnabled()
            tap(tr("تحديث المراجعة", "Update review"))
        }
        if (isRtl) correct("خلي الرزمة بآخر سعر بعناه للندى") else tap("Use previous price")
        val second = verify("168.00", "68.00")
        val line = first.obj("terms").rows("lines").first()
        assertEquals(line.obj("offer").str("choice_ref"), commands.last().second.obj("change").str("choice_ref"))
        fun edit(label: String, input: String) {
            compose.onNodeWithText(label + " · ", substring = true).performScrollTo().performClick()
            compose.onNodeWithText(tr("اعتماد البيع ", "Approve sale "), substring = true).assertIsNotEnabled()
            type(input)
            tap(tr("تحديث المراجعة", "Update review"))
        }
        if (isRtl) correct("قبضت ٨٠٫٥٠") else edit("Cash received", "80.50")
        val third = verify("168.00", "87.50")
        assertEquals(mapOf("kind" to "set_cash_received", "cash_received" to "80.50"), commands.last().second.obj("change").plain())
        if (isRtl) correct("قصدي خمسة رزم مش أربعة") else edit("Quantity · \u20664\u2069", "5")
        val fourth = verify("192.00", "111.50")
        assertEquals(mapOf("kind" to "set_quantity", "line_ref" to line.str("line_ref"), "quantity" to "5"),
            commands.last().second.obj("change").plain())
        assertEquals(3, fourth.obj("terms").rows("lines").size)
        listOf(first, second, third).forEachIndexed { index, retired ->
            assertEquals(retired.parent(), commands.filter { it.first == "revise" }[index].second.parent())
            assertThrows(IllegalStateException::class.java) { machine.confirm(retired) }
        }
        assertEquals(List(if (isRtl) 3 else 1) { "capabilities" } + listOf("turn", "revise", "revise", "revise"),
            commands.map { it.first })
        if (isRtl) {
            val draft = clarificationExamples().obj("draft")
            val terms = draft.obj("terms")
            val form = terms.obj("form")
            val customer = fourth.obj("terms").obj("customer")
            val inputs = form.rows("lines")
            val items = terms.rows("lines")
            val amended = recordJson(terms.properties + mapOf("customer" to customer, "subtotal" to "192.00", "total" to "192.00",
                "form" to (form.properties + mapOf("customer" to customer.str("label"),
                    "lines" to listOf(inputs.first().properties + ("quantity" to "5")) + inputs.drop(1))),
                "lines" to listOf(items.first().properties + mapOf("quantity" to "5", "total" to "120.00")) + items.drop(1)))
            val digest = Canonical.computeDigest(draft.pick("action") + ("terms" to amended)).value
            responses.add(recordJson(draft.properties + mapOf("terms" to amended, "review_digest" to digest)))
            tap("تصحيح الطلب")
            type("اعملها نقدي، لا، خلّيها عالحساب")
            tap("تحويل إلى مسودة بيع آجل")
            compose.onNodeWithText("حفظ المسودة فقط").performScrollTo().assertIsDisplayed()
            assertEquals("sale-handoff", commands.last().first)
            assertEquals(fourth.parent(), commands.last().second.parent())
            assertEquals(amended, machine.recordState.card!!.obj("terms"))
            assertThrows(IllegalStateException::class.java) { machine.confirm(fourth) }
            assertFalse(commands.any { it.first == "confirm" })
        }
    }

    @Test fun incompleteArabic() = incomplete(AppLanguage.AR)
    @Test fun incompleteEnglish() = incomplete(AppLanguage.EN)

    private fun incomplete(lang: AppLanguage) = with(lang) {
        show(lang)
        val fragments = listOf(
            tr("قبضت مية إلا خمسة", "I received a hundred minus five") to tr("بالأرقام", "in digits"),
            tr("موافق اعتمدها", "Yes, approve it") to tr("الكلام وحده", "Words alone"),
            tr("سجّل لحسن مية", "Record a hundred for Hasan") to tr("رصيدًا افتتاحيًا", "opening balance"),
            tr("بكم آخر مرة بعنا الورق بالكرتونة؟", "How much did we last sell paper by the carton?") to tr("الوحدة بالضبط", "exact unit"),
            tr("بعتله مش قبضت منه", "I sold to him, I didn't collect from him") to tr("لم يُسجّل قبض", "No payment recorded"),
            tr("بعته عالدفتر وما قبضت إشي", "I sold on credit and received nothing") to tr("لم يُسجّل قبض", "No payment recorded"),
            tr("اعملها نقدي، لا، خلّيها عالحساب", "Make it cash, no, put it on account") to tr("لم يُسجّل قبض", "No payment recorded")
        )
        val complete = tr("بكم آخر مرة بعنا الورق لحسن بالكرتونة؟", "How much did we last sell paper to Hasan by the carton?")
        type(complete)
        compose.onNodeWithText(tr("إرسال", "Send")).assertIsEnabled()
        for ((input, hint) in fragments) {
            assertFalse(validTranscript(profileExample("media/review"), input))
            type(input)
            compose.onNode(hasSetTextAction()).performImeAction()
            compose.onNodeWithText(tr("إرسال", "Send")).assertIsNotEnabled()
            compose.onNodeWithText(hint, substring = true).performScrollTo().assertIsDisplayed()
            compose.onNode(hasSetTextAction()).assertTextContains(input)
        }
        assertEquals(listOf("capabilities"), commands.map { it.first })
        responses.add(review(lang, 1))
        type(sale.obj("turn").obj("input").str("text"))
        tap(tr("إرسال", "Send"))
        val before = checkNotNull(machine.card)
        tap(tr("تصحيح الطلب", "Correct request"))
        type(fragments.first().first)
        tap(tr("تعديل المقبوض نقدًا", "Edit cash received"))
        compose.onNode(hasSetTextAction()).assertTextContains("100.00")
        compose.onNodeWithText(tr("اعتماد البيع ", "Approve sale "), substring = true).assertIsNotEnabled()
        tap(tr("تراجع", "Discard edit"))
        tap(tr("تصحيح الطلب", "Correct request"))
        for ((input, hint) in fragments) {
            type(input)
            val expected = if (hint == tr("لم يُسجّل قبض", "No payment recorded"))
                tr("ألغِ الطلب أولًا", "cancel this request first") else hint
            compose.onNodeWithText(expected, substring = true).performScrollTo().assertIsDisplayed()
            compose.onNode(hasSetTextAction()).assertTextContains(input)
            compose.onNodeWithText(tr("اعتماد البيع ", "Approve sale "), substring = true).assertIsNotEnabled()
            assertSame(before, machine.card)
        }
        responses.add(recordJson(before.parent() + mapOf("protocol_version" to 1, "card_version" to 1,
            "kind" to "status", "state" to "cancelled")))
        tap(tr("إلغاء", "Cancel"))
        assertNull(machine.card)
        assertEquals(listOf("capabilities", "turn", "cancel"), commands.map { it.first })
        assertEquals(before.parent(), commands.last().second.parent())
        compose.onNode(hasSetTextAction()).assertTextContains(fragments.last().first)
        compose.onNodeWithText(tr("إرسال", "Send")).assertIsNotEnabled()
        compose.onNodeWithText(tr("اعتماد البيع ", "Approve sale "), substring = true).assertDoesNotExist()
    }

    @Test fun cancellingPickerReturnsToOriginalQuestionWithoutSendingAgain() {
        machine = AssistantSession(api, store, "ILS", true, profilesEnabled = true, balanceChoicesEnabled = true,
            recordPermissions = grants)
        val examples = clarificationExamples()
        val question = examples.obj("ask").str("text")
        responses.add(examples.obj("choices"))
        show(AppLanguage.EN)
        type(question)
        tap("Send")
        tap("Cancel")
        compose.onNode(hasSetTextAction()).assertIsFocused().assertTextContains(question)
        assertNull(machine.balanceList)
        assertEquals(listOf("capabilities", "capabilities", "ask"), commands.map { it.first })
    }

    @Test fun customerHomonymsEnglish() = homonyms(AppLanguage.EN, false)
    @Test fun customerHomonymsArabic() = homonyms(AppLanguage.AR, false)
    @Test fun vendorHomonymsEnglish() = homonyms(AppLanguage.EN, true)
    @Test fun vendorHomonymsArabic() = homonyms(AppLanguage.AR, true)

    private fun homonyms(lang: AppLanguage, vendor: Boolean) = with(lang) {
        machine = AssistantSession(api, store, "ILS", true, profilesEnabled = true, balanceChoicesEnabled = true,
            recordPermissions = grants)
        val question = if (vendor) tr("قديش علينا لأحمد؟", "What do we owe Ahmad?")
            else tr("قديش إلنا عند أحمد؟", "How much does Ahmad owe us?")
        val base = clarificationExamples().obj("choices")
        val options = base.rows("choices").mapIndexed { i, row ->
            recordJson(row.properties + mapOf("label" to tr("أحمد", "Ahmad"), "code" to (if (vendor) "V$i" else "C$i")))
        }
        responses.add(recordJson(base.properties + mapOf("role" to if (vendor) "vendor" else "customer", "choices" to options)))
        val answer = StrictJsonParser.parseObject(contractFile("v1/examples/other.json")).obj("balance")
        responses.add(recordJson(answer.properties + mapOf("as_of" to "2026-12-29T08:02:00Z",
            "direction" to if (vendor) "owed_by_shop" else "owed_to_shop", "record" to options.last().pick("id", "label"))))
        show(lang)
        type(question)
        tap(tr("إرسال", "Send"))
        compose.onNodeWithText(if (vendor) tr("أي مورّد تقصد؟", "Which supplier do you mean?")
            else tr("أي زبون تقصد؟", "Which customer do you mean?")).assertIsDisplayed()
        compose.onNodeWithText("ILS", substring = true).assertDoesNotExist()
        assertNull(headers.last()["X-Assistant-Balance-Choice"])
        assertEquals(question, commands.last().second.str("text"))
        compose.onNodeWithText(options.last().str("code"), substring = true).performScrollTo().performClick()
        compose.onNodeWithText(options.last().str("code"), substring = true).performScrollTo().assertIsDisplayed()
        assertEquals(options.last().str("token"), headers.last()["X-Assistant-Balance-Choice"])
        assertEquals(question, commands.last().second.str("text"))
        compose.onNodeWithText("68.00 ILS", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(if (vendor) tr("له على المحل", "Owed by the shop") else tr("عليه للمحل", "Owes the shop"),
            substring = true).performScrollTo().assertIsDisplayed()
        assertEquals(listOf("capabilities", "capabilities", "ask", "ask"), commands.map { it.first })
    }

    @Test fun unpaidHandoffArabic() = unpaidHandoff(AppLanguage.AR)
    @Test fun unpaidHandoffEnglish() = unpaidHandoff(AppLanguage.EN)

    private fun handoffSession() = AssistantSession(api, store, "ILS", true, workflowsEnabled = true, recordsEnabled = true,
            draftsEnabled = true, recordStore = store, draftStore = store, postingEnabled = true,
            postingScope = PostingScope("walk-in", "warehouse", "MAIN"), recordPermissions = grants,
            recordPricePermission = true, handoffEnabled = true)
    private fun unpaidHandoff(lang: AppLanguage) = with(lang) {
        machine = handoffSession()
        responses.add(sale.obj("revised"))
        responses.add(clarificationExamples().obj("draft"))
        show(lang)
        type(sale.obj("turn").obj("input").str("text"))
        tap(tr("إرسال", "Send"))
        tap(tr("تصحيح الطلب", "Correct request"))
        type(tr("اعملها نقدي، لا، خلّيها عالحساب", "Make it cash, no, put it on account"))
        compose.onNode(hasText(tr("اعتماد البيع ", "Approve sale ") + "\u2066168.00 ILS\u2069") and hasClickAction()).assertIsNotEnabled()
        assertEquals("turn", commands.last().first)
        tap(tr("تحويل إلى مسودة بيع آجل", "Switch to unpaid draft"))
        compose.onNodeWithText(tr("اعتماد البيع ", "Approve sale "), substring = true).assertDoesNotExist()
        compose.onNodeWithText(tr("حفظ المسودة فقط", "Save draft only")).performScrollTo().assertIsDisplayed()
        assertEquals(listOf("capabilities", "capabilities", "capabilities", "turn", "sale-handoff"), commands.map { it.first })
    }

    @Test fun correctionsRequireExactCustomerUnitAndOriginalQuantity() {
        val first = review(AppLanguage.EN, 1)
        val paper = first.obj("terms").rows("lines").first()
        assertEquals(paper.obj("offer").str("choice_ref"), saleCorrection(first, "Use the last ream price for Al Nada Books")?.get("choice_ref"))
        assertEquals("5", saleCorrection(first, "I meant 5 reams not 4")?.get("quantity"))
        assertEquals("80.50", saleCorrection(first, "Cash received 80.5 ILS")?.get("cash_received"))
        for (invalid in listOf("Use the last carton price for Al Nada Books", "Use the last ream price for Ahmad",
            "I meant 5 reams not 3", "Cash received 80.501", "Cash received 172", "Cash received 0",
            "Cash received 80 and confirm", "ما قبضت ١٠٠", "موافق اعتمدها", "قبضت مية إلا خمسة")) {
            assertNull(invalid, saleCorrection(first, invalid))
        }
        val ten = recordJson(mapOf("terms" to mapOf("lines" to listOf(paper.properties + ("quantity" to "10")))))
        assertEquals("20", saleCorrection(ten, "قصدي عشرين رزمة مش عشرة")?.get("quantity"))
        assertEquals("200", saleCorrection(ten, "قصدي ميتين رزمة مش عشرة")?.get("quantity"))
        assertNull(saleCorrection(ten, "قصدي مية رزمة مش عشرين"))
        val repeated = recordJson(mapOf("terms" to mapOf("lines" to listOf(paper.plain(), paper.plain()),
            "customer" to first.obj("terms").obj("customer").plain())))
        assertNull(saleCorrection(repeated, "I meant 5 reams not 4"))
        assertNull(saleCorrection(repeated, "Use the last ream price for Al Nada Books"))
    }

    @Test fun mismatchedHistoricalUnitBlocksOfferAndSelectionEvenWithMatchingDigest() {
        for (revision in 1..2) {
            val card = review(AppLanguage.EN, revision, "carton")
            assertTrue(AssistantSchema.Review(card))
            assertThrows(IllegalArgumentException::class.java) { card.verifySale() }
        }
    }
}
