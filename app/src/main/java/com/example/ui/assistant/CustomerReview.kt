package com.example.ui.assistant

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.example.data.mobile.assistant.ReviewedStatement
import com.example.data.mobile.assistant.StatementQuery
import com.example.model.AppLanguage
import kotlinx.coroutines.CancellationException

internal typealias StatementReview = suspend () -> ReviewedStatement

@Composable
internal fun CustomerReviewButton(lang: AppLanguage, query: StatementQuery, company: String, read: StatementReview) = with(lang) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton({ open = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text(tr("مراجعة الكشف الكامل", "Review full statement"))
    }
    if (!open) return@with
    Dialog({ open = false }, properties = DialogProperties(usePlatformDefaultWidth = false, securePolicy = SecureFlagPolicy.SecureOn)) {
        var statement by remember { mutableStateOf<ReviewedStatement?>(null) }
        var failed by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            try {
                statement = read()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
            }
        }
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(horizontal = 16.dp)) {
                TextButton({ open = false }, Modifier.heightIn(min = 48.dp)) { Text(tr("رجوع", "Back")) }
                val result = statement
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                    item {
                        Text(tr("كشف حساب زبون", "Customer statement"), style = MaterialTheme.typography.titleLarge)
                        Text(tr("للمراجعة فقط. الإرسال غير متاح.", "Review only. Sending is unavailable."))
                    }
                    if (failed) item {
                        Text(tr("تعذّر التحقق من الكشف. ارجع واطلب الكشف مجددًا.", "Couldn’t verify the statement. Go back and request it again."))
                    } else if (result == null) item { CircularProgressIndicator() }
                    else {
                        val ledger = result.ledger
                        item {
                            Text(company, style = MaterialTheme.typography.titleMedium)
                            Text(result.name + " · " + isolate(query.code))
                            Text(isolate(query.from + " – " + query.to) + " · " + isolate(query.currency))
                            Text(tr("أول المدة", "Opening") + " · " + isolate(ledger.openingBalance.toPlainString()))
                            Text(tr("مدين", "Debit") + " · " + isolate(ledger.totalDebits.toPlainString()))
                            Text(tr("دائن", "Credit") + " · " + isolate(ledger.totalCredits.toPlainString()))
                            Text(tr("آخر المدة", "Closing") + " · " + isolate(ledger.closingBalance.toPlainString()))
                        }
                        items(ledger.entries) { row ->
                            HorizontalDivider()
                            Text(isolate(row.date) + " · " + statementType(row.type) + " · " + isolate(row.number))
                            Text(tr("مدين", "Debit") + " " + isolate(row.debit.toPlainString()) + " · " +
                                tr("دائن", "Credit") + " " + isolate(row.credit.toPlainString()))
                            Text(tr("الرصيد", "Balance") + " · " + isolate(row.balance.toPlainString()))
                        }
                    }
                }
            }
        }
    }
}
