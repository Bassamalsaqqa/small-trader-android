package com.example.data.mobile.offline

import com.example.data.mobile.outbox.OutboxStatus
import java.math.BigDecimal

/** Only the receipt reference, historical cash and delivery state belong in the queue UI. */
data class PendingCashSale(
    val reference: String,
    val settled: BigDecimal,
    val currency: String,
    val status: OutboxStatus
)

class OfflineQueueSummary(val sales: List<PendingCashSale>) {
    val count get() = sales.size
    val totals = sales.groupingBy { it.currency }.fold(BigDecimal.ZERO) { sum, sale -> sum.add(sale.settled) }
    val canSync = sales.any {
        it.status == OutboxStatus.PENDING || it.status == OutboxStatus.UNKNOWN_ACK || it.status == OutboxStatus.IN_FLIGHT
    }
}
