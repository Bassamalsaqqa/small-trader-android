package com.example.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.model.AppLanguage
import com.example.model.WesternFormatters
import com.example.viewmodel.TraderUiState

/** A local receipt and an unanswered online request have different next steps. */
internal fun saleDeliveryLabel(lang: AppLanguage, status: String?, local: Boolean): String? =
    when (status?.lowercase()) {
        "pending" -> if (local) lang.tr("بانتظار الإرسال", "Waiting to send")
            else lang.tr("بانتظار التحقق من البيع", "Sale needs verification")
        "in_flight" -> lang.tr("الإرسال قيد التحقّق", "Checking delivery")
        "unknown_ack" -> lang.tr("لم يصل تأكيد البيع", "No confirmation received")
        "conflict" -> lang.tr("البيع يحتاج إلى مراجعة", "Sale needs review")
        "auth_blocked" -> lang.tr("المبيعات مقفلة", "Sales are locked")
        "rejected" -> lang.tr("رُفض البيع", "Sale rejected")
        null, "confirmed" -> null
        else -> lang.tr("تعذّر تحديد حالة البيع", "Sale status unavailable")
    }

@Composable
internal fun SaleRecoveryScreen(
    state: TraderUiState,
    onCheck: () -> Unit,
    onAcknowledge: () -> Unit,
    onRetry: ((com.example.data.HeldSaleRetry) -> Unit)? = null
) {
    val lang = state.language
    val receipt = state.activeReceipt
    val rejected = receipt?.outboxStatus == "rejected"
    val locked = state.isSaleQueueLocked || receipt?.outboxStatus == "auth_blocked"
    val checking = state.isSubmittingSale
    val retry = state.heldSaleRetry?.takeIf {
        !locked && !state.isSaleRetryDenied && onRetry != null && state.isPaymentUnverifiedHold && !state.isScopeInvalidated && !state.isNetworkOffline &&
            !state.isOfflineSyncing && state.currentSaleClientEventId == it.eventId &&
            receipt != null && receipt.clientEventId == it.eventId && receipt.salePayloadDigest == it.digest &&
            receipt.outboxStatus in setOf("pending", "in_flight", "unknown_ack")
    }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 24.dp).testTag("cash_payment_screen"),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().testTag("held_sale_status_card"),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                saleDeliveryLabel(lang, receipt?.outboxStatus, local = false)
                    ?: lang.tr("تعذّر التحقق من البيع", "Sale could not be verified"),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() }
            )
            if (receipt != null) {
                val currency = receipt.normalizedCurrency
                Text(lang.tr("إجمالي البيع", "Sale total"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    WesternFormatters.formatReceiptMoneyBidi(receipt.netTotalExact, currency, lang),
                    style = MaterialTheme.typography.headlineLarge.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("held_sale_amount")
                )
                if (receipt.hasLocalTenderDetails) {
                    val received = WesternFormatters.formatReceiptMoneyBidi(receipt.cashReceivedExact, currency, lang)
                    val change = WesternFormatters.formatReceiptMoneyBidi(receipt.changeReturnedExact, currency, lang)
                    Text(lang.tr("المستلم $received · الباقي $change", "Received $received · Change $change"))
                } else if (rejected) {
                    Text(lang.tr("تحقّق من النقد المستلم والباقي. التفاصيل غير متاحة.",
                        "Check the cash and change. Tender details are unavailable."))
                }
                receipt.clientEventId?.takeIf { it.isNotBlank() }?.let { reference ->
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    Text(lang.tr("مرجع العملية", "Sale reference"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("\u2066$reference\u2069", style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.testTag("held_sale_reference"))
                }
            }
        }
        Text(
            when {
                rejected -> lang.tr(
                    "لم تصدر فاتورة. عالج أي نقد استلمته خارج التطبيق قبل المتابعة. التأكيد لا يسجّل دفعة أو استرداداً.",
                    "No invoice was issued. Handle any cash collected outside the app. Acknowledging records no payment or refund."
                )
                locked -> lang.tr(
                    "اطلب من المدير مراجعة هذا البيع باستخدام المرجع. لا تكرّر البيع. لا تقبض المبلغ مرة أخرى.",
                    "Ask your manager to review this sale using the reference. Do not repeat the sale. Do not collect cash again."
                )
                state.isSaleRetryDenied -> lang.tr(
                    "اطلب من المدير مراجعة صلاحياتك، ثم سجّل الدخول من جديد وتحقّق من البيع. لا تقبض المبلغ مرة أخرى.",
                    "Ask your manager to review your permissions, then sign back in and check this sale. Do not collect cash again."
                )
                receipt?.outboxStatus == "conflict" -> lang.tr(
                    "راجع العملية مع المسؤول بهذا المرجع. لا تكرّر البيع أو القبض.",
                    "Review this reference with your manager. Do not repeat the sale or collect cash again."
                )
                retry != null -> lang.tr(
                    "لم يجد الخادم هذا البيع. راجع المبلغ قبل إعادة إرسال البيع نفسه. لا تقبض المبلغ مرة أخرى.",
                    "The server found no record of this sale. Review the amount before retrying the same sale. Do not collect cash again."
                )
                receipt?.outboxStatus == "in_flight" -> lang.tr(
                    "قد يكون الإرسال جاريًا. انتظر قليلًا ثم تحقّق من الحالة. لا تقبض المبلغ مرة أخرى.",
                    "This sale may still be sending. Wait a moment and check again. Do not collect cash again."
                )
                else -> lang.tr(
                    "لا تكرّر البيع أو تقبض المبلغ مرة أخرى. تحقّق عند الاتصال لمعرفة إن صدرت الفاتورة.",
                    "Do not repeat the sale or collect cash again. Check when connected to see if an invoice was issued."
                )
            },
            style = MaterialTheme.typography.bodyLarge
        )
        if (locked && rejected) Text(state.saleLockMessage(lang))
        if (!locked) Button(
            onClick = if (rejected) onAcknowledge else onCheck,
            enabled = !checking,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .testTag(if (rejected) "acknowledge_rejected_cash" else "check_held_status_button")
        ) {
            Text(when {
                checking -> lang.tr("لحظة…", "Please wait…")
                rejected -> lang.tr("عالجت النقد، عودة لتعديل البيع", "Cash handled, return to edit")
                else -> lang.tr("تحقّق من حالة البيع", "Check sale status")
            }, style = MaterialTheme.typography.titleMedium)
        }
        if (retry != null && onRetry != null) {
            OutlinedButton(
                onClick = { onRetry(retry) },
                enabled = !checking,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("retry_held_sale_button")
            ) {
                Text(lang.tr("إعادة إرسال البيع نفسه", "Retry original sale"), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}
