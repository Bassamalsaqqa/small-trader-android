package com.example.data.mobile.assistant

import com.example.data.mobile.contract.*
import com.example.data.mobile.readclient.*
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

internal fun updateExamples() = StrictJsonParser.parseObject(contractFile("updates/v1/examples.json"))

class AssistantUpdatesTest {
    private val examples = updateExamples()
    private fun example(path: String, i: Int) = examples.rows(path)[i].obj("response")

    @Test fun allExchangesRequireOnlyUpdateVersionAndRejectEmptyChanges() {
        for (route in Update.entries) for (row in examples.rows(route.path)) {
            val input = row.obj("request")
            val output = row.obj("response")
            assertTrue(route.request(input))
            assertTrue(route.response(output))
            assertFalse(route.request(Json(input.properties + ("record_version" to input.require("update_version")))))
            assertFalse(route.response(Json(output.properties - "update_version")))
            assertFalse(Record.valueOf(route.name).request(input))
            if (input["form"] != null && input.obj("form")["changes"] != null) {
                val form = Json(input.obj("form").properties + ("changes" to Json(emptyMap())))
                assertFalse(route.request(Json(input.properties + ("form" to form))))
            }
        }
    }

    @Test fun exactRevisionsAndTargetsForBothLanguages() {
        for ((i, row) in examples.rows("confirm").withIndex()) {
            val first = example("prepare", i)
            val next = example("revise", i)
            val action = RecordAction.from(next.str("action"))
            first.verifyRecord(action, examples.rows("prepare")[i].obj("request").obj("form"))
            next.verifyRecord(action, examples.rows("revise")[i].obj("request").obj("form"))
            next.verifyRecordIdentities(first, action)
            val input = row.obj("request")
            assertEquals(input, recordJson(recordCommand(next, input.str("request_key"), input.str("client_event_id"))))
            val result = row.obj("response")
            val terms = next.obj("terms")
            val digest = terms.targetDigest(action)
            result.verifyTarget(action, digest)
            val sameSource = if (action == RecordAction.Convert) terms.obj("source") else next.obj("company")
            val record = Json(result.obj("record").properties + ("id" to sameSource.require("id")))
            assertThrows(IllegalArgumentException::class.java) {
                Json(result.properties + ("record" to record)).verifyTarget(action, digest)
            }
            val wrong = Json(terms.properties + ("currency" to StrictJsonString("USD")))
            assertThrows(IllegalArgumentException::class.java) {
                Json(next.properties + ("terms" to wrong)).verifyRecordIdentities(first, action)
            }
        }
    }

    @Test fun lostEditAndSaveRecoverOnlyThroughOriginalUpdateRoute() =
        verifyRecovery(examples, RecordProfile.Change, "updates")

    @Test fun lostProductEditAndSaveUseOnlyCatalogRoute() =
        verifyRecovery(catalogExamples(), RecordProfile.Catalog, "catalog")

    @Test fun directoryRecoveryRetainsExactCodes() =
        verifyRecovery(StrictJsonParser.parseObject(contractFile("directories/v1/examples.json")), RecordProfile.Directories, "directories")

    @Test fun quoteRecoveryRetainsOnlyTheAuthorizedTransition() =
        verifyRecovery(StrictJsonParser.parseObject(contractFile("quotes/v1/examples.json")), RecordProfile.Quotes, "quotes")

    @Test fun purchaseRecoveryOmitsCostsAndSupplierReference() =
        verifyRecovery(StrictJsonParser.parseObject(contractFile("purchases/v1/examples.json")), RecordProfile.Purchases, "purchases")

    @Test fun recoveredTransferRejectsCollidingIncomingIdAndPreservesProof() =
        verifyRecovery(StrictJsonParser.parseObject(contractFile("inventory/v1/examples.json")), RecordProfile.Inventory, "inventory")

    @Test fun customerAndSupplierReturnsRecoverWithIndependentGrantsAndVoidStatus() {
        for (file in listOf("examples", "purchase-examples")) {
            val examples = StrictJsonParser.parseObject(contractFile("returns/v1/$file.json"))
            verifyRecovery(examples, RecordProfile.Returns, "returns")
            for (row in examples.rows("prepare")) {
                val review = row.obj("response")
                val terms = review.obj("terms")
                val action = RecordAction.from(review.str("action"))
                val other = Json(terms.properties + ("line_id" to terms.obj("product").require("id")))
                assertThrows(IllegalArgumentException::class.java) { other.verifyReturnRevision(terms) }
                val bad = Json(terms.properties + ("outstanding_after" to terms.require("outstanding_before")))
                assertThrows(IllegalArgumentException::class.java) {
                    Json(review.properties + ("terms" to bad)).verifyReturn(action, terms.obj("form"))
                }
            }
        }
    }

    @Test fun openingStockRequiresCostPermissionAndRecoversTheOriginalMovement() =
        verifyRecovery(StrictJsonParser.parseObject(contractFile("stock_openings/v1/examples.json")), RecordProfile.StockOpenings, "stock_openings")

    @Test fun openingJournalUsesSixPlaceHalfUpValuation() {
        fun journal(quantity: String, cost: String) = recordJson(mapOf(
            "quantity_base" to quantity, "form" to mapOf("unit_cost_base" to cost)
        )).openingCreatesJournal()
        assertFalse(journal("1.000000", "0.00"))
        assertFalse(journal("0.000049", "0.01"))
        assertTrue(journal("0.000050", "0.01"))
        assertTrue(journal("0.000001", "0.50"))
        assertTrue(journal("99999999999999.999999", "99999999999999.99"))
    }

    @Test fun openingStockRejectsAnExistingBalanceOrLot() {
        val examples = StrictJsonParser.parseObject(contractFile("stock_openings/v1/examples.json"))
        val terms = examples.rows("prepare").map { it.obj("response").obj("terms") }.first { it["lot"] is Json }
        val input = terms.obj("form")
        val lot = terms.obj("lot")
        val prior = Json(lot.properties + ("id" to terms.obj("product").require("id")))
        for ((key, value) in listOf("warehouse_after" to StrictJsonString("999999.000000"), "lot" to prior)) {
            assertThrows(IllegalArgumentException::class.java) {
                Json(terms.properties + (key to value)).verifyCorrection(RecordAction.OpeningStock, input)
            }
        }
    }

    @Test fun correctionRecoveryRejectsReusedMovementIdAcrossAllFiveActions() =
        verifyRecovery(StrictJsonParser.parseObject(contractFile("corrections/v1/examples.json")), RecordProfile.Corrections, "corrections")

    @Test fun payrollBindsNamedPartiesAndRequiresCommitBeforeExpiry() {
        val data = StrictJsonParser.parseObject(contractFile("payroll/v1/examples.json"))
        val parent = data.rows("prepare").first().obj("response")
        val review = data.rows("revise").first().obj("response")
        for (key in listOf("actor", "company")) {
            val changed = Json(review.obj(key).properties + ("label" to StrictJsonString("Other")))
            assertThrows(IllegalArgumentException::class.java) {
                Json(review.properties + (key to changed)).verifyRecordIdentities(parent, RecordAction.Advance)
            }
        }
        val saved = data.rows("confirm").first().obj("response")
        val proof = recordJson(review.payrollProof() + review.pick("expires_at"))
        saved.verifyPayrollEvidence(proof, "posted", true)
        saved.verifyPayrollEvidence(proof, "reversed", false)
        for (status in listOf(null, "reversed", "active")) {
            assertThrows(IllegalArgumentException::class.java) { saved.verifyPayrollEvidence(proof, status, true) }
        }
        for (time in listOf(review.str("expires_at"), "2026-12-30T23:59:59Z")) {
            val late = Json(saved.properties + ("saved_at" to StrictJsonString(time)))
            assertThrows(IllegalArgumentException::class.java) { late.verifyPayrollEvidence(proof, "posted", false) }
        }
    }

    @Test fun inverseDocumentsPreserveOriginalNumberWithDistinctIdentity() =
        verifyRecovery(StrictJsonParser.parseObject(contractFile("payroll_reversals/v1/examples.json")),
            RecordProfile.PayrollReversal, "payroll_reversals")

    @Test fun payrollApprovalsBindSourcesAndRecoverOriginalReceipts() =
        verifyRecovery(StrictJsonParser.parseObject(contractFile("payroll/v1/examples.json")), RecordProfile.Payroll, "payroll")

    @Test fun staleCancellationCannotDisplaceNewerPayrollEvidence() =
        verifyRecovery(StrictJsonParser.parseObject(contractFile("payroll_reversals/v1/examples.json")),
            RecordProfile.PayrollReversal, "payroll_reversals", reject = true)

    @Test fun payrollRejectionStillRequiresLookup() =
        verifyRecovery(StrictJsonParser.parseObject(contractFile("payroll/v1/examples.json")), RecordProfile.Payroll, "payroll", reject = true)

    @Test fun employeeCreationAndEditsRecoverByCodeWithoutStoringIdentityFields() =
        verifyRecovery(StrictJsonParser.parseObject(contractFile("staff/v1/examples.json")), RecordProfile.Staff, "staff")

    @Test fun employeeDatesUseGregorianCalendarAndRejectHiddenFormatting() {
        for (value in listOf("1000-01-01", "1582-10-10", "1996-02-29", "9999-12-31")) {
            assertTrue(recordJson(mapOf("hire_date" to value)).validIdentityFields())
        }
        for (value in listOf("0999-12-31", "1500-02-29", "2026-04-31")) {
            assertFalse(recordJson(mapOf("hire_date" to value)).validIdentityFields())
        }
        for (value in listOf("A\u200BB", "A\u00ADB", "A\u2028B", " 001")) {
            assertFalse(recordJson(mapOf("name" to value)).validIdentityFields())
        }
    }

    @Test fun openingReceiptsSurviveReversalWithoutReposting() =
        verifyRecovery(StrictJsonParser.parseObject(contractFile("openings/v1/examples.json")), RecordProfile.Openings, "openings")

    @Test fun onlyStockOpeningCanFinishAfterVerifiedRejection() {
        verifyRecovery(StrictJsonParser.parseObject(contractFile("stock_openings/v1/examples.json")),
            RecordProfile.StockOpenings, "stock_openings", reject = true)
        verifyRecovery(StrictJsonParser.parseObject(contractFile("returns/v1/examples.json")),
            RecordProfile.Returns, "returns", reject = true)
    }

    @Test fun initialReturnCannotEstablishALaterVoid() =
        verifyRecovery(StrictJsonParser.parseObject(contractFile("returns/v1/purchase-examples.json")),
            RecordProfile.Returns, "returns", initialVoid = true)

    private fun verifyRecovery(examples: Json, profile: RecordProfile, route: String,
                               reject: Boolean = false, initialVoid: Boolean = false) {
        fun example(path: String, i: Int) = examples.rows(path)[i].obj("response")
        for (i in examples.rows("prepare").indices) {
            val caps = example("capabilities", 0)
            val company = caps.obj("company").str("id")
            val action = RecordAction.from(example("prepare", i).str("action"))
            var evidence: Json? = null
            val store = object : Recovery {
                override fun read() = evidence
                override fun replace(expected: Json?, next: Json?) {
                    assertEquals(expected, evidence)
                    evidence = next
                }
            }
            val calls = mutableListOf<String>()
            var revision: Json? = null
            val transport = object : ReadClientTransport {
                override fun execute(request: TransportRequest): TransportResponse {
                    EndpointSecurity.validateMethodAndPath(request.method, request.path)
                    val path = request.path.removePrefix("/api/mobile/assistant/v1/companies/$company/$route/")
                    calls += path
                    val input = StrictJsonParser.parseObject(checkNotNull(request.body))
                    val response = when (path) {
                        "capabilities" -> caps
                        "prepare" -> example(path, i)
                        "revise" -> {
                            if (revision == null) {
                                revision = input
                                throw IOException()
                            }
                            assertEquals(revision, input)
                            example(path, i)
                        }
                        "confirm" -> {
                            val saved = checkNotNull(evidence)
                            assertEquals(input.event(), saved.event())
                            if (action.bindsTarget) assertEquals(example("revise", i).obj("terms").targetDigest(action), saved.str("target_digest"))
                            else if (action.payroll) {
                                assertEquals(example("revise", i).payrollProof(), saved.pick("action_digest", "target_digest"))
                                for (key in listOf("employee", "employee_code", "amount", "account", "salary", "advance", "net")) {
                                    assertNull(saved[key])
                                }
                            } else assertNull(saved["target_digest"])
                            assertNull(saved["vendor_invoice_number"])
                            assertNull(saved["unit_cost"])
                            assertNull(saved["action_ref"])
                            assertNull(saved["record_version"])
                            assertEquals(1, saved.require(profile.version).asInt())
                            assertEquals(1, RecordProfile.entries.count { saved[it.version] != null })
                            assertNull(saved["form"])
                            assertNull(saved["terms"])
                            if (action.employee) for (key in listOf("code", "name", "phone", "job_title", "hire_date", "changes")) {
                                assertNull(saved[key])
                            }
                            if (!initialVoid) throw IOException()
                            val result = example("confirm", i)
                            Json(result.properties + input.properties.filterKeys { it in result.properties })
                        }
                        "status" -> {
                            assertEquals(checkNotNull(evidence).event(), input.event())
                            val result = example("confirm", i)
                            if (reject) {
                                val rejected = examples.rows("status").first { it.obj("response").str("state") == "rejected" }.obj("response")
                                val stale = action.payroll && calls.count { it == "status" } > 1
                                val now = if (stale) example("confirm", i).str("saved_at") else rejected.str("checked_at")
                                val bound = Json(rejected.properties + input.properties.filterKeys { it in rejected.properties } +
                                    mapOf("checked_at" to StrictJsonString(now), "state" to StrictJsonString(if (stale) "cancelled" else "rejected")))
                                return TransportResponse(200, mapOf("Content-Type" to "application/json", "Cache-Control" to "no-store",
                                    "X-Assistant-Started-At" to now, "X-Assistant-Time" to now), CanonicalJsonSerializer.serialize(bound))
                            }
                            if (!initialVoid && action.excludesEntities && calls.count { it == "status" } == 1) {
                                val record = Json(result.obj("record").properties +
                                    ((if (action.payroll || action.singleWarehouse || action.opening || action.returning) "id" else "incoming_id") to example("revise", i).obj("terms").obj(if (action.payroll) "employee" else if (action.opening) "party" else "product").require("id")))
                                val altered = Json(result.properties + ("record" to record))
                                return TransportResponse(200, mapOf("Content-Type" to "application/json", "Cache-Control" to "no-store",
                                    "X-Assistant-Started-At" to result.str("saved_at"), "X-Assistant-Time" to result.str("saved_at"),
                                    "X-Assistant-Record-Status" to "posted"), CanonicalJsonSerializer.serialize(
                                        Json(altered.properties + input.properties.filterKeys { it in altered.properties })))
                            }
                            Json(result.properties + input.properties.filterKeys { it in result.properties })
                        }
                        else -> error("Unexpected route")
                    }
                    val time = if (path == "status" || path == "confirm") "09:03:00" else "09:01:00"
                    val day = example("confirm", i).str("saved_at").substringBefore("T")
                    val now = day + "T" + time + "Z"
                    val thirdLookup = calls.count { it == "status" } == 3
                    val lifecycle = when {
                        initialVoid || (thirdLookup && action.returning) -> "void"
                        thirdLookup && (action.opening || (action.payroll && !action.payrollReversal)) -> "reversed"
                        action.opening || action.payroll || (thirdLookup && action.excludesEntities) -> "posted"
                        else -> "accepted"
                    }
                    return TransportResponse(200, mapOf("Content-Type" to "application/json", "Cache-Control" to "no-store",
                        "X-Assistant-Started-At" to now, "X-Assistant-Time" to now, "X-Assistant-Shop-Date" to day,
                        "X-Assistant-Record-Status" to lifecycle), CanonicalJsonSerializer.serialize(response))
                }
            }
            val api = AssistantClient(transport, "https://example.invalid", company, caps.obj("actor").str("id"), { "synthetic" }, {})
            val required = if (action.payroll) action.payrollGrants()
            else if (action.employee) setOf("ai.assistant.use", "employees.view", "employees.manage")
            else if (action == RecordAction.SaleReturn) setOf("ai.assistant.use", "inventory.stock.view", "sales.return.create",
                "sales.return.post", "sales.invoice.view", "customers.view", "sales.return.view")
            else if (action == RecordAction.PurchaseReturn) setOf("ai.assistant.use", "inventory.stock.view", "vendors.view",
                "purchasing.purchase.view", "purchasing.cost.view", "purchasing.return.view", "purchasing.return.manage", "ai.purchases.use")
            else if (action.opening) setOf("ai.assistant.use", "settings.accounting.manage") +
                (if (action == RecordAction.CustomerOpening) setOf("customers.view", "customers.manage")
                else setOf("vendors.view", "vendors.manage", "purchasing.cost.view"))
            else setOf("inventory.stock.view", "ai.assistant.use",
                if (action.singleWarehouse) "inventory.stock.adjust" else "inventory.stock.transfer") +
                (if (action == RecordAction.OpeningStock) setOf("inventory.cost.view") else emptySet())
            if (action == RecordAction.PurchaseReturn) {
                val disabled = RecordSession(api, store, recordPermissions = required) { 0L }
                disabled.discover(profile)
                assertTrue(disabled.state.actions.isEmpty() && calls.isEmpty())
            }
            if (action.excludesEntities || action.employee) for (missing in required) {
                val denied = RecordSession(api, store, recordPermissions = (required + "inventory.cost.view") - missing, purchaseReturnsEnabled = true) { 0L }
                denied.discover(profile)
                if (action == RecordAction.ReversePayment && missing == "money.cash.view") {
                    assertEquals(listOf(RecordAction.ReverseEntry), denied.state.actions)
                    assertEquals(listOf("capabilities"), calls)
                    calls.clear()
                } else assertTrue(denied.state.actions.isEmpty())
                assertThrows(IllegalStateException::class.java) {
                    denied.prepare(action, examples.rows("prepare")[i].obj("request").obj("form"))
                }
                assertTrue(calls.isEmpty())
            }
            if (action == RecordAction.PricedIncrease) {
                val restricted = RecordSession(api, store, recordPermissions = required) { 0L }
                restricted.discover(profile)
                assertFalse(action in restricted.state.actions)
                assertTrue(RecordAction.Increase in restricted.state.actions)
                assertEquals(listOf("capabilities"), calls)
                calls.clear()
            }
            val session = RecordSession(api, store, recordPermissions = required + "inventory.cost.view", purchaseReturnsEnabled = true) { 0L }
            session.discover(profile)
            session.prepare(action, examples.rows("prepare")[i].obj("request").obj("form"))
            val parent = checkNotNull(session.state.card)
            assertThrows(IOException::class.java) {
                session.prepare(action, examples.rows("revise")[i].obj("request").obj("form"), parent)
            }
            session.recoverRevision()
            assertThrows(IllegalStateException::class.java) { session.save(parent) }
            if (initialVoid) {
                session.save(checkNotNull(session.state.card))
                assertNull(session.state.lifecycle)
                session.lookup()
                assertEquals("void", session.state.lifecycle)
                assertEquals(1, calls.count { it == "confirm" })
                session.finish()
                continue
            }
            assertThrows(IOException::class.java) { session.save(checkNotNull(session.state.card)) }
            val recoveryGrants = required - setOf("ai.assistant.use", "employees.manage", "payroll.salary.post", "payroll.salary.pay", "payroll.salary.reverse")
            if (action.employee || action.payroll) {
                val proof = checkNotNull(evidence)
                for (grant in recoveryGrants) {
                    val denied = RecordSession(api, store, recordPermissions = recoveryGrants - grant) { 0L }
                    assertThrows(AssistantFailure::class.java) { denied.restore() }
                    assertEquals(proof, evidence)
                }
            }
            val restored = RecordSession(api, store, recordPermissions = recoveryGrants) { 0L }
            assertTrue(restored.restore())
            if (reject) {
                restored.lookup()
                assertEquals("rejected", restored.state.card!!.str("state"))
                if (action.payroll) {
                    val latest = checkNotNull(evidence)
                    assertTrue(latest.require("observed_at").asLong() > instant(example("confirm", i).str("saved_at")))
                    val restarted = RecordSession(api, store, recordPermissions = recoveryGrants) { 0L }
                    assertTrue(restarted.restore())
                    assertThrows(IllegalArgumentException::class.java) { restarted.lookup() }
                    assertEquals(latest, evidence)
                    assertFalse(restarted.state.canFinish)
                }
                if (action == RecordAction.OpeningStock) {
                    assertEquals("rejected", checkNotNull(evidence).str("terminal"))
                    assertTrue(restored.state.canFinish)
                    restored.finish()
                    assertNull(evidence)
                } else {
                    assertFalse(restored.state.canFinish)
                    assertThrows(IllegalStateException::class.java) { restored.finish() }
                    assertNull(checkNotNull(evidence)["terminal"])
                }
                assertEquals(1, calls.count { it == "confirm" })
                continue
            }
            if (action.excludesEntities) {
                val proof = checkNotNull(evidence)
                assertEquals(example("revise", i).receiptExclusions(), proof.strings("excluded_ids"))
                assertThrows(IllegalArgumentException::class.java) { restored.lookup() }
                assertEquals(proof, evidence)
                assertNull(restored.state.card)
            }
            restored.lookup()
            assertEquals(example("confirm", i).obj("record"), restored.state.card!!.obj("record"))
            if (action.opening || action.payroll) assertEquals("posted", restored.state.lifecycle)
            else if (action.quoteStatus) assertEquals("accepted", restored.state.lifecycle)
            else assertNull(restored.state.lifecycle)
            if (action.excludesEntities) {
                restored.lookup()
                assertEquals(if (action.returning) "void" else if (action.opening || (action.payroll && !action.payrollReversal)) "reversed" else "posted", restored.state.lifecycle)
                assertEquals(example("confirm", i).obj("record"), restored.state.card!!.obj("record"))
            }
            restored.finish()
            assertNull(evidence)
            assertEquals(listOf("capabilities", "prepare", "revise", "revise", "confirm", "status") +
                (if (action.excludesEntities) listOf("status", "status") else emptyList()), calls)
        }
    }
}
