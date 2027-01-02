package com.example.ui.assistant

import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.data.mobile.assistant.*
import com.example.model.AppLanguage
import kotlinx.coroutines.delay

@Composable
internal fun SharingStart(lang: AppLanguage, page: StatementState, enabled: Boolean, run: RunTask) = with(lang) {
    HorizontalDivider()
    Text(tr("تجربة مشاركة عبر واتساب", "WhatsApp sharing simulation"), style = MaterialTheme.typography.titleMedium)
    Text(tr("تشمل النسخة الصادرة كل العملات للفترة نفسها، بما فيها الأرصدة الافتتاحية. لن تُرسل رسالة.",
        "The issued copy includes all currencies for these dates, including opening balances. No message will be sent."))
    OutlinedButton({ run { reviewSharing(page) } }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = enabled) {
        Text(tr("مراجعة كل العملات والمستلم", "Review all currencies and recipient"))
    }
}

@Composable
internal fun SharingPanel(lang: AppLanguage, state: SharingState, enabled: Boolean, run: RunTask, historyEnabled: Boolean = false) = with(lang) {
    val review = state.review
    val receipt = state.receipt
    val wide = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    Text(tr("محاكاة واتساب فقط", "WhatsApp simulation only"), style = MaterialTheme.typography.titleLarge)
    Text(tr("لن تصل أي رسالة إلى الزبون.", "No message will reach the customer."))
    if (receipt != null) {
        if (receipt.str("state") == "simulated") {
            Text(tr("اكتملت المحاكاة", "Simulation recorded") + " · " + isolate(receipt.str("simulated_at")))
        } else {
            Text(tr("أُغلقت المراجعة من دون محاكاة.", "Review closed without simulation."))
        }
        Button({ run { finishSharing() } }, wide, enabled = enabled) { Text(tr("تم", "Done")) }
    } else if (state.pending) {
        Text(tr("لم تتأكد النتيجة. التحقق يُغلق الموافقة إن لم تُنفّذ ولا يكررها.",
            "Result unknown. Checking closes an unprocessed approval and never repeats it."))
        Button({ run { reconcileSharing() } }, wide, enabled = enabled) {
            Text(tr("التحقق من الطلب الأصلي", "Check original approval"))
        }
    } else if (review != null) {
        var expired by remember(state) { mutableStateOf(SystemClock.elapsedRealtime() >= state.deadline) }
        LaunchedEffect(state) {
            delay((state.deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0))
            expired = true
        }
        Text(tr("نسخة ثابتة لكل العملات عند الإصدار. قد تختلف عن رصيد اليوم.",
            "All currencies as issued. This frozen copy may differ from today’s balance."))
        Text(review.obj("company").str("label"), style = MaterialTheme.typography.titleMedium)
        val issuedName = review.obj("party").str("label")
        state.selectedName?.takeIf { it != issuedName }?.let { Text(tr("الزبون المختار", "Selected customer") + " · " + it) }
        Text(tr("الاسم في الكشف", "Name on statement") + " · " + issuedName + " · " + isolate(review.str("party_code")))
        Text(isolate(review.str("from") + " – " + review.str("to")))
        Text(tr("لغة الكشف", "Statement language") + " · " + if (review.str("locale") == "ar") tr("العربية", "Arabic") else tr("الإنجليزية", "English"))
        Text(tr("المستلم المعتمد عبر واتساب", "Verified WhatsApp recipient") + " · " + isolate(review.str("recipient")))
        Text(tr("صدرت في", "Issued") + " · " + isolate(review.str("issued_at")))
        Text(tr("ينتهي الرابط في", "Link expires") + " · " + isolate(review.str("expires_at")))
        Text(tr("يمكن إلغاء الرابط في إدارة المشاركات على الويب.", "Revoke the link in the web share manager."))
        for (ledger in review.rows("currencies")) {
            HorizontalDivider()
            val code = ledger.str("currency")
            Text(isolate(code), style = MaterialTheme.typography.titleLarge)
            fun Json.amount(key: String) = isolate(str(key) + " " + code)
            Text(tr("أول المدة", "Opening") + " · " + ledger.amount("opening"))
            Text(tr("مدين", "Debit") + " · " + ledger.amount("debits"))
            Text(tr("دائن", "Credit") + " · " + ledger.amount("credits"))
            Text(tr("آخر المدة", "Closing") + " · " + ledger.amount("closing"))
            for (entry in ledger.rows("rows")) {
                HorizontalDivider()
                Text(isolate(entry.str("date")) + " · " + isolate(entry.str("number")))
                Text(tr("مدين", "Debit") + " · " + entry.amount("debit"))
                Text(tr("دائن", "Credit") + " · " + entry.amount("credit"))
                Text(tr("الرصيد", "Balance") + " · " + entry.amount("balance"))
            }
        }
        HorizontalDivider()
        Text(tr("المستلم عبر واتساب", "WhatsApp recipient") + " · " + isolate(review.str("recipient")))
        Text(if (expired) tr("انتهت المراجعة. ارجع وراجع النسخة مجددًا.", "Review expired. Go back and review again.")
            else tr("تنتهي المراجعة في", "Review expires") + " · " + isolate(review.str("review_expires_at")))
        var editing by remember(review) { mutableStateOf(false) }
        Button({ run { approveSharing(review) } }, wide, enabled = enabled && !expired && !editing) {
            Text(tr("اعتماد محاكاة كل العملات فقط", "Approve simulation for all currencies"))
        }
        if (historyEnabled) CustomerHistoryPanel(lang, enabled, true, onEditing = { editing = it }) { action ->
            run { stopCustomerReview(review, action == HistoryAction.CORRECT) }
        } else OutlinedButton({ run { cancelSharing() } }, wide, enabled = enabled) { Text(tr("إلغاء", "Cancel")) }
    }
}
