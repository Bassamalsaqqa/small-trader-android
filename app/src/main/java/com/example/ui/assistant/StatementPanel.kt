package com.example.ui.assistant

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.data.mobile.assistant.*
import com.example.model.AppLanguage
import com.example.ui.components.TraderField

@Composable
internal fun StatementPanel(lang: AppLanguage, state: StatementState, enabled: Boolean, run: RunTask, review: StatementReview? = null) = with(lang) {
    var selected by remember(state.metrics) { mutableStateOf(state.query?.metric) }
    fun title(metric: String) = if (metric == "customers.statement") tr("كشف حساب زبون", "Customer statement")
        else if (metric == PAYROLL_STATEMENT) tr("كشف رواتب موظف", "Employee payroll statement")
        else tr("كشف حساب مورد", "Supplier statement")
    val metric = state.query?.metric ?: if (state.search != null) PAYROLL_STATEMENT else selected
    if (metric == null) {
        state.metrics.forEach { item ->
            OutlinedButton({ selected = item }, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(title(item))
            }
        }
        return@with
    }
    val result = state.result
    val query = state.query
    Text(title(metric), style = MaterialTheme.typography.titleLarge)
    val payroll = metric == PAYROLL_STATEMENT
    if (!enabled && payroll) return@with
    if (state.search != null) {
        val matches = state.search.rows("matches")
        Text(if (matches.isEmpty()) tr("لا توجد نتائج", "No matches") else tr("اختر الموظف", "Select employee"))
        for (match in matches) {
            OutlinedButton({ run { selectEmployee(match, StatementQuery(metric, "", state.currency, "", "")) } },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(isolate(match.str("code")) + " · " + isolate(match.str("label")))
            }
        }
        if (state.search.require("more").asBoolean()) Text(tr("توجد نتائج أخرى. حدّد البحث أكثر.", "More matches. Narrow your search."))
        TextButton({ run { closeStatement() } }) { Text(tr("رجوع", "Back")) }
        return@with
    }
    if (result == null || query == null) {
        var input by remember(metric, query) {
            mutableStateOf(query ?: StatementQuery(metric, "", state.currency, "", ""))
        }
        @Composable fun field(label: String, value: String, change: (String) -> Unit) {
            TraderField(value, change, Modifier.fillMaxWidth(), label = { Text(label) }, enabled = enabled, singleLine = true)
        }
        if (payroll && state.employeeLabel != null) {
            Text(isolate(state.employeeLabel) + " · " + isolate(input.code))
        } else if (payroll) {
            field(tr("رمز الموظف أو بداية الاسم", "Employee code or name prefix"), input.code) { input = input.copy(code = it) }
            OutlinedButton({ val prefix = input.code; run { findEmployee(prefix) } }, enabled = enabled && input.code.reportText(64, 2)) {
                Text(tr("بحث عن موظف", "Find employee"))
            }
        } else field(if (metric == "customers.statement") tr("رمز الزبون", "Customer code") else tr("رمز المورد", "Supplier code"),
            input.code) { input = input.copy(code = it) }
        field(tr("رمز العملة", "Currency code"), input.currency) { input = input.copy(currency = it.uppercase()) }
        field(tr("من YYYY-MM-DD", "From YYYY-MM-DD"), input.from) { input = input.copy(from = it) }
        field(tr("إلى YYYY-MM-DD", "To YYYY-MM-DD"), input.to) { input = input.copy(to = it) }
        Text(tr("اختر فترة لا تتجاوز ٣٦٦ يومًا وتنتهي اليوم أو قبله.", "Choose up to 366 days ending today or earlier."))
        val valid = remember(input) {
            runCatching {
                val request = recordJson(input.request(1, state.partyId, uuid()) + ("protocol_version" to 1))
                if (payroll) StaffReport.Read.request(request) else Statement.Read.request(request)
            }.getOrDefault(false)
        }
        Button({ val submitted = input; run { showStatement(submitted) } }, enabled = enabled && valid) {
            Text(tr("عرض الكشف", "View statement"))
        }
    } else {
        Text(result.obj("company").str("label") + " · " + result.obj("party").str("label") + " · " + isolate(query.code))
        Text(isolate(query.from + " – " + query.to) + " · " + isolate(query.currency))
        Text(tr("وقت القراءة", "Read at") + " · " + isolate(result.str("as_of")) + " · " + isolate(result.str("timezone")))
        val summary = result["summary"] as? Json
        if (payroll) {
            val balances = result.obj("summary")
            Text(tr("أرصدة نهاية الفترة", "Outstanding at period end"), style = MaterialTheme.typography.titleMedium)
            Text(tr("الرواتب المستحقة", "Salary owed") + " · " + isolate(balances.str("salary_outstanding")))
            Text(tr("السلف المتبقية", "Outstanding advances") + " · " + isolate(balances.str("advance_outstanding")))
        } else if (summary == null) Text(tr("لا توجد سجلات بهذه العملة.", "No records in this currency."))
        else {
            Text(tr("ملخص الفترة كاملة", "Full period summary"), style = MaterialTheme.typography.titleMedium)
            Text(tr("أول المدة", "Opening") + " · " + isolate(summary.str("opening")))
            Text(tr("مدين", "Debit") + " · " + isolate(summary.str("debits")))
            Text(tr("دائن", "Credit") + " · " + isolate(summary.str("credits")))
            Text(tr("آخر المدة", "Closing") + " · " + isolate(summary.str("closing")))
        }
        if (review != null && enabled && metric == "customers.statement") {
            key(state, review) { CustomerReviewButton(lang, query, result.obj("company").str("label"), review) }
        }
        val page = result.require("page").asInt()
        val total = result.require("total").asInt()
        Text(tr("الصفحة", "Page") + " " + page + " · " + tr("إجمالي الحركات", "Total entries") + " " + total)
        result.rows("rows").forEach { row ->
            HorizontalDivider()
            val type = statementType(row.str("type"))
            Text(isolate(row.str("date")) + " · " + type + " · " + isolate(row.str("number")))
            if (payroll) {
                Text(isolate(row.str("amount") + " " + query.currency))
                return@forEach
            }
            Text(tr("مدين", "Debit") + " " + isolate(row.str("debit")) + " · " + tr("دائن", "Credit") + " " + isolate(row.str("credit")))
            Text(tr("الرصيد", "Balance") + " · " + isolate(row.str("balance")))
        }
        Text(tr("تُحدّث كل صفحة عند فتحها.", "Each page is refreshed when opened."))
        if (page > 1) OutlinedButton({ run { showStatement(query, page - 1) } }, enabled = enabled) { Text(tr("السابق", "Previous")) }
        if (page * 5 < total) OutlinedButton({ run { showStatement(query, page + 1) } }, enabled = enabled) { Text(tr("التالي", "Next")) }
    }
    TextButton({ selected = null; if (query != null) run { closeStatement() } }, enabled = enabled) { Text(tr("رجوع", "Back")) }
}

internal fun AppLanguage.statementType(type: String) = when (type) {
    "salary_entry" -> tr("صافي الراتب", "Net salary")
    "employee_advance" -> tr("سلفة موظف", "Employee advance")
    "salary_payment" -> tr("دفع راتب", "Salary payment")
    "salary_entry_reversal" -> tr("عكس صافي الراتب", "Net salary reversal")
    "employee_advance_reversal" -> tr("عكس سلفة", "Advance reversal")
    "salary_payment_reversal" -> tr("عكس دفع راتب", "Salary payment reversal")
    "opening_balance" -> tr("رصيد افتتاحي", "Opening balance")
    "reversal" -> tr("عكس قيد", "Reversal")
    "currency_allocation" -> tr("تخصيص عملة", "Currency allocation")
    "payment_reversal" -> tr("عكس دفعة", "Payment reversal")
    "invoice" -> tr("فاتورة بيع", "Sale invoice")
    "return" -> tr("مرتجع بيع", "Sales return")
    "payment" -> tr("دفعة زبون", "Customer payment")
    "purchase" -> tr("شراء", "Purchase")
    "purchase_return" -> tr("مرتجع شراء", "Purchase return")
    "vendor_payment" -> tr("دفعة مورد", "Supplier payment")
    else -> tr("حركة", "Entry")
}
