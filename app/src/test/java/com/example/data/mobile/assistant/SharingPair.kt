package com.example.data.mobile.assistant

import com.example.data.mobile.contract.StrictJsonParser
import com.example.data.mobile.readclient.ReadClientTransport
import com.example.data.mobile.readclient.TransportRequest
import com.example.data.mobile.readclient.TransportResponse
import java.io.IOException

/** Only the isolated pair calls this. First hold a request back, then drop an already committed reply. */
internal fun verifySharingPair(
    handoff: Json, upstream: ReadClientTransport, origin: String, token: () -> String,
    grants: Set<String>, store: () -> Recovery
) {
    check(handoff.str("sharing") == "07d59cf78707f4dc29380ec4d7c8df6f2ca2997ac68dfb82ac0efcaf74245e19")
    val company = handoff.str("company")
    val actor = handoff.str("actor")
    val periods = handoff.strings("sharing_to")
    check(periods.distinct().size == 2 && periods.size == 2)
    for ((index, end) in periods.withIndex()) {
        var delayed: TransportRequest? = null
        var original: Json? = null
        var attempts = 0
        val wire = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                if (!request.path.endsWith("/sharing/approve")) return upstream.execute(request)
                check(++attempts == 1)
                val command = StrictJsonParser.parseObject(checkNotNull(request.body))
                check(checkNotNull(store().read()).properties == command.properties - "approved")
                if (index == 0) delayed = request else {
                    val response = upstream.execute(request)
                    check(response.statusCode == 200)
                    original = StrictJsonParser.parseObject(response.body)
                }
                throw IOException("Synthetic interruption")
            }
        }
        val api = AssistantClient(wire, origin, company, actor, token, { error("Denied") })
        val query = StatementQuery("customers.statement", "000940", "ILS", handoff.str("sharing_from"), end)
        val request = query.request(1, handoff.str("sharing_party"), uuid())
        val page = api.statement(Statement.Read, request)
        page.card.verifyStatement(recordJson(request + ("protocol_version" to 1)), page.started, page.observed)
        val selection = StatementState(metrics = listOf(query.metric), query = query, result = page.card,
            partyId = handoff.str("sharing_party"))
        fun restart() = StatementSharing(api, store(), grants, { System.nanoTime() / 1_000_000 }, { true })
        val flow = restart()
        check(!flow.restore())
        flow.discover()
        flow.review(selection)
        val review = checkNotNull(flow.state.review)
        check(review.str("recipient") == "•••• 2030" && review.rows("currencies").any { it.rows("rows").isNotEmpty() })
        try {
            flow.approve(review)
            error("Interruption missing")
        } catch (_: IOException) {
            check(flow.state.pending)
        }
        val recovered = restart()
        check(recovered.restore())
        recovered.reconcile()
        val receipt = checkNotNull(recovered.state.receipt)
        if (index == 0) {
            check(receipt.str("state") == "not_simulated")
            val late = upstream.execute(checkNotNull(delayed))
            check(late.statusCode == 200 && StrictJsonParser.parseObject(late.body) == receipt)
        } else {
            check(receipt.str("state") == "simulated" && receipt == original)
        }
        check(attempts == 1)
        recovered.finish()
        check(store().read() == null)
    }
}
