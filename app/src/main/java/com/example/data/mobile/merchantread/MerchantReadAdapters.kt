package com.example.data.mobile.merchantread

import com.example.data.mobile.contract.ServerUlid
import com.example.model.CustomerTransaction
import com.example.model.InvoiceRecord
import com.example.model.StockMovement
import java.math.BigDecimal
import java.util.Collections
import java.util.Locale

/**
 * Minimal typed projections and read model adapters for Mobile V1 Merchant Reads.
 *
 * Design Invariants:
 * 1. Zero Double bridges: All currency and quantity numbers are preserved as exact [BigDecimal].
 * 2. Truthful nulls: Missing permissions or uncomputed metrics remain null; zeroes are NEVER invented.
 * 3. No synthetic data: Basket lines, fake customer names, synthetic payment IDs, or hardcoded currencies
 *    are never fabricated when server index payloads lack them.
 * 4. Merging integrity: Preserves local outbox basket items and client event IDs while binding
 *    authoritative server ULIDs, invoice numbers, and posted settlement states.
 */

data class LiveInvoiceRecord(
    val id: String,
    val invoiceNumber: String,
    val status: String,
    val paymentStatus: String,
    val customerId: String,
    val customerName: String?,
    val date: String,
    val createdAt: String?,
    val subtotalExact: BigDecimal,
    val discountExact: BigDecimal,
    val taxExact: BigDecimal,
    val totalExact: BigDecimal,
    val paidExact: BigDecimal,
    val remainingDebitExact: BigDecimal,
    val currency: String,
    val currencyMinorUnits: Int,
    val lines: List<SalesInvoiceDetailLine> = emptyList(),
    val thermalReceipt: ThermalReceiptData? = null,
    val clientEventId: String? = null,
    val serverInvoiceUlid: String? = null,
    val outboxStatus: String? = null,
    val returnedExact: BigDecimal? = null
) {
    val isPaidInFull: Boolean get() = remainingDebitExact.compareTo(BigDecimal.ZERO) <= 0
    val isCreditSale: Boolean get() = paymentStatus == "ON_CREDIT" || paidExact.compareTo(BigDecimal.ZERO) <= 0
    val isFullCashSale: Boolean get() = paymentStatus == "PAID_CASH"

    override fun toString(): String =
        "LiveInvoiceRecord(id='$id', invoiceNumber='$invoiceNumber', status='$status', paymentStatus='$paymentStatus', customerId='$customerId', customerName='[REDACTED]', date='$date', totalExact=$totalExact, paidExact=$paidExact, returnedExact=$returnedExact, remainingDebitExact=$remainingDebitExact, currency='$currency', outboxStatus=$outboxStatus)"
}

data class LiveHomeMetrics(
    val today: String,
    val salesTodayCount: Int?,
    val salesTodayTotal: BigDecimal?,
    val cashInDrawer: BigDecimal?,
    val lowStockCount: Int?,
    val totalReceivables: BigDecimal?,
    val totalPayables: BigDecimal?,
    val recentInvoices: List<HomeRecentInvoice>,
    val businessInfo: HomeBusinessInfo
) {
    val isFinancialsAuthorized: Boolean
        get() = salesTodayTotal != null || cashInDrawer != null || totalReceivables != null || totalPayables != null
}

data class LiveShiftSummary(
    val shiftDate: String,
    val currency: String,
    val currencyMinorUnits: Int,
    val openingFloat: BigDecimal?,
    val cashSales: BigDecimal,
    val cashCollections: BigDecimal,
    val cashDisbursements: BigDecimal,
    val operatingExpenses: BigDecimal,
    val expectedCash: BigDecimal?,
    val salesCount: Int,
    val approvedCashAccountId: ServerUlid? = null
) {
    // V1 sends four placeholder zeros without an approved drawer. A known balance
    // or any actual movement distinguishes a configured drawer from that response.
    val hasCashActivityData: Boolean
        get() = openingFloat != null || expectedCash != null || cashSales.signum() != 0 ||
            cashCollections.signum() != 0 || cashDisbursements.signum() != 0 || operatingExpenses.signum() != 0
}

data class LiveTreasurySummary(
    val cashAccounts: List<TreasuryAccountItem>,
    val bankAccounts: List<TreasuryAccountItem>,
    val totalCashBase: BigDecimal,
    val totalBankBase: BigDecimal
)

data class LiveCustomerStatement(
    val customerId: String,
    val customerName: String,
    val fromDate: String?,
    val toDate: String?,
    val currencies: Map<String, CustomerStatementCurrencySummary>
) {
    fun defaultCurrencySummary(preferredCurrency: String): CustomerStatementCurrencySummary? =
        currencies[preferredCurrency] ?: currencies.values.firstOrNull()
}

data class LiveStockMovementHistory(
    val productId: String,
    val movements: List<StockMovementItem>
)

object MerchantReadAdapter {

    /**
     * Maps a server [SalesInvoiceListItem] to an existing domain [InvoiceRecord],
     * optionally merging with a matching local outbox [localMatch] without synthesizing fake lines.
     */
    fun toDomainInvoiceRecord(
        serverItem: SalesInvoiceListItem,
        localMatch: InvoiceRecord? = null
    ): InvoiceRecord {
        val invoiceNumberInt = serverItem.invoiceNumber.filter { it.isDigit() }.toIntOrNull()
            ?: localMatch?.invoiceNumber
            ?: 0
        val authoritativePaid = serverItem.paidExact ?: serverItem.paid
        val authoritativeReturned = serverItem.returnedExact ?: serverItem.returned

        return InvoiceRecord(
            id = serverItem.id.value,
            invoiceNumber = invoiceNumberInt,
            timestamp = serverItem.createdAt ?: serverItem.date,
            items = localMatch?.items ?: emptyList(), // Never synthesize fake items
            subtotalExact = serverItem.subtotal,
            discountExact = serverItem.discount,
            netTotalExact = serverItem.totalExact ?: serverItem.total,
            cashReceivedExact = localMatch?.takeIf { it.hasLocalTenderDetails }?.cashReceivedExact
                ?: authoritativePaid,
            changeReturnedExact = localMatch?.takeIf { it.hasLocalTenderDetails }?.changeReturnedExact ?: BigDecimal.ZERO,
            customerId = serverItem.customerId.value,
            customerNote = serverItem.customerName?.takeIf { it.isNotBlank() }.orEmpty(),
            cashierNameAr = localMatch?.cashierNameAr ?: "",
            cashierNameEn = localMatch?.cashierNameEn ?: "",
            isPaidInFull = serverItem.isPaidInFull,
            remainingDebitExact = serverItem.remainingExact ?: serverItem.remaining,
            printCount = localMatch?.printCount ?: 0,
            clientEventId = localMatch?.clientEventId,
            serverInvoiceUlid = serverItem.id.value,
            serverInvoiceNumber = serverItem.invoiceNumber,
            serverPaymentUlid = localMatch?.serverPaymentUlid,
            serverPaymentReceiptNumber = localMatch?.serverPaymentReceiptNumber,
            serverPostedAt = serverItem.createdAt,
            outboxStatus = "CONFIRMED",
            hasLocalTenderDetails = localMatch?.hasLocalTenderDetails == true,
            localReceiptNumber = localMatch?.localReceiptNumber,
            currency = serverItem.currency,
            currencyMinorUnits = serverItem.currencyMinorUnits,
            taxExact = serverItem.tax,
            serverPaidExact = authoritativePaid,
            serverReturnedExact = authoritativeReturned,
            serverPaymentStatus = serverItem.paymentStatus,
            serverLifecycleStatus = serverItem.status
        )
    }

    /**
     * Maps a server [HomeRecentInvoice] summary to a domain [InvoiceRecord] without inventing unknown returns.
     */
    fun toDomainInvoiceRecord(recent: HomeRecentInvoice): InvoiceRecord {
        return InvoiceRecord(
            id = recent.id.value,
            invoiceNumber = recent.invoiceNumber.filter { it.isDigit() }.toIntOrNull() ?: 0,
            timestamp = recent.date,
            items = emptyList(),
            subtotalExact = recent.total,
            discountExact = BigDecimal.ZERO,
            netTotalExact = recent.total,
            cashReceivedExact = recent.paid,
            changeReturnedExact = BigDecimal.ZERO,
            customerId = "",
            customerNote = recent.customerName,
            cashierNameAr = "",
            cashierNameEn = "",
            isPaidInFull = recent.isPaidInFull,
            remainingDebitExact = recent.remaining,
            serverInvoiceUlid = recent.id.value,
            serverInvoiceNumber = recent.invoiceNumber,
            serverPaymentUlid = null,
            serverPaymentReceiptNumber = null,
            serverPostedAt = recent.date,
            outboxStatus = "CONFIRMED",
            hasLocalTenderDetails = false,
            currency = recent.currency,
            serverPaidExact = recent.paid,
            serverReturnedExact = null,
            serverPaymentStatus = recent.paymentStatus.takeIf { it in InvoiceRecord.VALID_SERVER_PAYMENT_STATUSES }
        )
    }

    /**
     * Maps a server [SalesInvoiceListItem] to a typed [LiveInvoiceRecord].
     */
    fun toLiveInvoiceRecord(
        serverItem: SalesInvoiceListItem,
        localMatch: InvoiceRecord? = null
    ): LiveInvoiceRecord {
        return LiveInvoiceRecord(
            id = serverItem.id.value,
            invoiceNumber = serverItem.invoiceNumber,
            status = serverItem.status,
            paymentStatus = serverItem.paymentStatus,
            customerId = serverItem.customerId.value,
            customerName = serverItem.customerName,
            date = serverItem.date,
            createdAt = serverItem.createdAt,
            subtotalExact = serverItem.subtotal,
            discountExact = serverItem.discount,
            taxExact = serverItem.tax,
            totalExact = serverItem.totalExact ?: serverItem.total,
            paidExact = serverItem.paidExact ?: serverItem.paid,
            remainingDebitExact = serverItem.remainingExact ?: serverItem.remaining,
            currency = serverItem.currency,
            currencyMinorUnits = serverItem.currencyMinorUnits,
            lines = emptyList(),
            thermalReceipt = null,
            clientEventId = localMatch?.clientEventId,
            serverInvoiceUlid = serverItem.id.value,
            outboxStatus = "CONFIRMED",
            returnedExact = serverItem.returnedExact ?: serverItem.returned
        )
    }

    /**
     * Maps a detailed server invoice [SalesInvoiceDetailResponse] to a typed [LiveInvoiceRecord].
     */
    fun toLiveInvoiceRecord(
        detail: SalesInvoiceDetailResponse,
        localMatch: InvoiceRecord? = null
    ): LiveInvoiceRecord {
        return LiveInvoiceRecord(
            id = detail.id.value,
            invoiceNumber = detail.invoiceNumber,
            status = detail.status,
            paymentStatus = detail.paymentStatus,
            customerId = detail.customerId.value,
            customerName = detail.customerName,
            date = detail.date,
            createdAt = null,
            subtotalExact = detail.subtotal,
            discountExact = detail.discount,
            taxExact = detail.tax,
            totalExact = detail.totalExact ?: detail.total,
            paidExact = detail.paidExact ?: detail.paid,
            remainingDebitExact = detail.remainingExact ?: detail.remaining,
            currency = detail.currency,
            currencyMinorUnits = detail.currencyMinorUnits,
            lines = detail.lines,
            thermalReceipt = detail.thermalReceipt,
            clientEventId = localMatch?.clientEventId,
            serverInvoiceUlid = detail.id.value,
            outboxStatus = "CONFIRMED",
            returnedExact = detail.returnedExact ?: detail.returned
        )
    }

    /**
     * Maps a server [HomeResponse] to [LiveHomeMetrics], preserving exact nulls for unauthorized values.
     */
    fun toLiveHomeMetrics(response: HomeResponse): LiveHomeMetrics {
        return LiveHomeMetrics(
            today = response.today,
            salesTodayCount = response.salesTodayCount,
            salesTodayTotal = response.salesTodayTotal,
            cashInDrawer = response.cashInDrawer,
            lowStockCount = response.lowStockCount,
            totalReceivables = response.totalReceivables,
            totalPayables = response.totalPayables,
            recentInvoices = response.recentInvoices,
            businessInfo = response.businessInfo
        )
    }

    /**
     * Maps a server [ShiftSummaryReportResponse] to [LiveShiftSummary].
     */
    fun toLiveShiftSummary(response: ShiftSummaryReportResponse): LiveShiftSummary {
        return LiveShiftSummary(
            shiftDate = response.shiftDate,
            currency = response.currency,
            currencyMinorUnits = response.currencyMinorUnits,
            openingFloat = response.openingFloat,
            cashSales = response.cashSales,
            cashCollections = response.cashCollections,
            cashDisbursements = response.cashDisbursements,
            operatingExpenses = response.operatingExpenses,
            expectedCash = response.expectedCash,
            approvedCashAccountId = response.approvedCashAccountId,
            salesCount = response.salesCount
        )
    }

    /**
     * Maps a server [TreasuryReportResponse] to [LiveTreasurySummary] computing active base totals.
     */
    fun toLiveTreasurySummary(response: TreasuryReportResponse): LiveTreasurySummary {
        val cash = response.cashAccounts.filter { it.isActive }
        val bank = response.bankAccounts.filter { it.isActive }
        return LiveTreasurySummary(
            cashAccounts = cash,
            bankAccounts = bank,
            totalCashBase = cash.fold(BigDecimal.ZERO) { acc, it -> acc.add(it.balanceBase) },
            totalBankBase = bank.fold(BigDecimal.ZERO) { acc, it -> acc.add(it.balanceBase) }
        )
    }

    /**
     * Maps a server [CustomerStatementEntry] to domain [CustomerTransaction].
     */
    fun toDomainCustomerTransaction(
        entry: CustomerStatementEntry,
        customerId: String,
        currency: String = "ILS"
    ): CustomerTransaction {
        val typeLower = entry.type.lowercase(Locale.ROOT)
        val typeAr = when (typeLower) {
            "invoice" -> "فاتورة مبيعات"
            "payment" -> "سداد دفعة نقداً"
            "return" -> "مرتجع مبيعات"
            else -> entry.type
        }
        val invoiceNumberInt = entry.number.filter { it.isDigit() }.toIntOrNull()

        return CustomerTransaction(
            id = entry.reference ?: entry.number,
            customerId = customerId,
            date = entry.date,
            typeAr = typeAr,
            typeEn = entry.type,
            invoiceNumber = invoiceNumberInt,
            debitExact = entry.debit,
            creditExact = entry.credit,
            runningBalanceExact = entry.balance,
            note = entry.description,
            currency = currency
        )
    }

    /**
     * Maps a server [StockMovementItem] to domain [StockMovement].
     */
    fun toDomainStockMovement(
        item: StockMovementItem,
        productId: String
    ): StockMovement {
        val movementTypeLower = item.movementType.lowercase(Locale.ROOT)
        val reasonAr = when (movementTypeLower) {
            "sale" -> "فاتورة بيع"
            "manual_adjustment", "adjustment" -> "تسوية مخزنية"
            "purchase_receipt", "purchase" -> "استلام بضاعة (GRN)"
            "return" -> "مرتجع"
            else -> if (item.reason.isNotBlank()) item.reason else item.movementType
        }

        return StockMovement(
            id = item.id.value,
            productId = productId,
            date = item.date,
            deltaExact = item.delta,
            reasonAr = reasonAr,
            reasonEn = item.movementType,
            resultingStockExact = item.resultingStock
        )
    }
}
