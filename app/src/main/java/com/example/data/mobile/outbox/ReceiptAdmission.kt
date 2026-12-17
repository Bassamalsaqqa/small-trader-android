package com.example.data.mobile.outbox

import com.example.data.mobile.contract.StrictJsonArray
import com.example.data.mobile.contract.StrictJsonParser

// Purchase line ULIDs also identify legacy requests that stored only the line array.
private fun receiptLines(bytes: ByteArray): Set<String> {
    val root = StrictJsonParser.parse(bytes.decodeToString(throwOnInvalidSequence = true))
    val lines = if (root is StrictJsonArray) root else root.asObject().require("lines").asArray()
    return lines.elements.map { it.asObject().require("purchase_line_id").asString() }
        .toSet().also { require(it.isNotEmpty()) }
}

internal fun MerchantCommandStore.receiptsForLine(
    company: String, actor: String, device: String, line: String
) = pendingReceipts(company, actor, device).filter { line in receiptLines(decryptPayload(it)) }

// Called inside the same SQLite transaction (or memory lock) as insertion.
internal fun MerchantCommandStore.checkReceiptAdmission(
    company: String, actor: String, device: String, operation: String, bytes: ByteArray
) {
    val lines = receiptLines(bytes)
    for (other in pendingReceipts(company, actor, device)) {
        check(other.commandId == operation || receiptLines(decryptPayload(other)).none { it in lines }) {
            "Resolve the previous receipt for this line first"
        }
    }
}
