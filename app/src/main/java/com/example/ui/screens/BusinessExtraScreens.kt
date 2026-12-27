package com.example.ui.screens

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material3.Switch
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.PointOfSale
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.Store
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.SwitchAccount
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.data.cashCountNotes
import com.example.model.AppLanguage
import com.example.model.ExpenseCategory
import com.example.model.ExpenseEntry
import com.example.model.TraderScreen
import com.example.viewmodel.ExpenseRecovery
import com.example.viewmodel.ReadStatus
import com.example.model.UserSession
import com.example.model.WesternFormatters
import com.example.ui.components.SelectAllNumericOutlinedTextField
import com.example.ui.components.StitchBadge
import com.example.ui.components.StitchBadgeTone
import com.example.ui.components.StitchBidiUtils
import com.example.ui.components.StitchCard
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.TraderTheme
import com.example.viewmodel.TraderUiState
import java.math.BigDecimal
import kotlin.math.abs

/**
 * Returns an appropriate Material Icon for each ExpenseCategory.
 */
private fun expenseCategoryIcon(category: ExpenseCategory): ImageVector = when (category) {
    ExpenseCategory.RENT -> Icons.Default.Store
    ExpenseCategory.ELECTRICITY_WATER -> Icons.Default.Receipt
    ExpenseCategory.TRANSPORT -> Icons.Default.LocalShipping
    ExpenseCategory.SALARIES -> Icons.Default.Payments
    ExpenseCategory.MAINTENANCE -> Icons.Default.ShoppingBag
    ExpenseCategory.OTHER -> Icons.Default.AccountBalanceWallet
}

// ============================================================================
// 1. OPERATING EXPENSES & EXPENSE HISTORY (ST-44 v02 Canonical)
// ============================================================================

internal fun filteredExpenseTotals(entries: List<ExpenseEntry>): Map<String, BigDecimal> =
    entries.groupBy { it.currency }.mapValues { (_, rows) ->
        rows.sumOf { if (it.reversed) BigDecimal.ZERO else it.amountExact }
    }

@Composable
fun ExpensesScreen(
    state: TraderUiState,
    onOpenAddExpenseDialog: () -> Unit,
    onRetry: () -> Unit = {},
    onDismissFeedback: () -> Unit = {}
) {
    val lang = state.language
    val financial = TraderTheme.financial
    val canManageExpenses = state.currentSession.canRecordExpense()
    val demo = state.currentSession.isDemoSession
    val status = state.readStatusFor(TraderScreen.EXPENSES)

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedCategory by remember(lang, state.expenseDenialRevision) { mutableStateOf<String?>(null) }

    val filteredExpenses = remember(state.expenses, searchQuery, selectedCategory, lang) {
        val q = searchQuery.trim().lowercase()
        state.expenses.filter { exp ->
            val matchesCat = selectedCategory == null || exp.categoryLabel(lang) == selectedCategory
            if (!matchesCat) return@filter false
            if (q.isEmpty()) return@filter true
            exp.titleAr.lowercase().contains(q) ||
                exp.titleEn.lowercase().contains(q) ||
                exp.categoryLabel(lang).lowercase().contains(q) ||
                exp.categoryLabel(if (lang == AppLanguage.AR) AppLanguage.EN else AppLanguage.AR).lowercase().contains(q) ||
                exp.date.contains(q)
        }
    }

    val filteredTotals = remember(filteredExpenses, state.businessInfo) {
        filteredExpenseTotals(filteredExpenses).map { (currency, total) ->
            state.businessInfo.expenseMoney(total, currency)
        }.joinToString("\n")
    }

    val shopDay = if (demo) state.todayDate else state.expenseShopToday
    val todayExpenses = remember(state.expenses, shopDay) {
        if (shopDay == null) emptyList() else state.expenses.filter { it.date.startsWith(shopDay) }
    }

    val feedbackMessage = if (lang == AppLanguage.AR) {
        state.lastExpenseActionMessageAr
    } else {
        state.lastExpenseActionMessageEn
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("expenses_screen")
    ) {
        // Sticky Header / Summary Section adhering to Stitch ST-44 v02
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 0.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Screen Title & Action Bar Hero Card
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = state.businessInfo.name(lang),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = lang.tr("المصاريف التشغيلية", "Operating Expenses"),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        if (canManageExpenses) {
                            Button(
                                onClick = onOpenAddExpenseDialog,
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                ),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("add_expense_button")
                            ) {
                                val pending = state.expenseRecovery != null
                                Icon(if (pending) Icons.Default.Refresh else Icons.Default.Add, null, Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (pending) lang.tr("تحقّق من المصروف", "Check expense")
                                        else lang.tr("تسجيل مصروف", "Add expense"),
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold)
                                )
                            }
                        }
                    }
                }

                // Cashier Role Notice
                if (!canManageExpenses) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("cashier_expense_restriction_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = lang.tr(
                                    "يمكنك عرض المصاريف فقط.",
                                    "You have read-only access to expenses."
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // Feedback Banner
                if (feedbackMessage != null) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (state.isExpenseActionError) financial.debitContainer else financial.incomeContainer,
                        border = BorderStroke(
                            1.dp,
                            if (state.isExpenseActionError) financial.debit.copy(alpha = 0.35f)
                            else financial.income.copy(alpha = 0.35f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("expense_feedback_banner")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = feedbackMessage,
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                color = if (state.isExpenseActionError) financial.debit else financial.income,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = onDismissFeedback,
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = lang.tr("إغلاق", "Dismiss"),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                if (!demo) {
                    when (status) {
                        ReadStatus.FAILED -> TextButton(onClick = onRetry) {
                            Text(lang.tr("تعذر تحميل المصاريف. إعادة المحاولة", "Expenses unavailable. Retry"))
                        }
                        ReadStatus.LOADING -> Text(lang.tr("جارٍ تحميل المصاريف…", "Loading expenses…"))
                        ReadStatus.READY -> Text(lang.tr("آخر ٥٠ مصروفًا كحد أقصى", "Up to 50 most recent expenses"))
                    }
                } else StitchCard(
                    shape = RoundedCornerShape(12.dp),
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentPadding = PaddingValues(14.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f, fill = false),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PointOfSale,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = lang.tr(
                                        "فترة الصندوق: الوردية الحالية (${state.todayDate})",
                                        "Cash Period: Current Shift (${state.todayDate})"
                                    ),
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = financial.warningContainer
                            ) {
                                Text(
                                    text = lang.tr("خصم نقدي مباشر", "Cash Drawer Deduction"),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = financial.warning,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Bottom
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = lang.tr("إجمالي مصاريف الوردية", "Today's Shift Expenses"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = StitchBidiUtils.formatIls(state.shiftExpensesIls),
                                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                                    color = financial.debit
                                )
                                Text(
                                    text = lang.tr(
                                        "${todayExpenses.size} سندات مقيدة بالوردية",
                                        "${todayExpenses.size} shift vouchers"
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = lang.tr("إجمالي كل السجلات", "All-Time Recorded"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = StitchBidiUtils.formatIls(state.totalExpensesIls),
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = lang.tr(
                                        "${state.expenses.size} سند إجمالي",
                                        "${state.expenses.size} total entries"
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // Search & Filter Row
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("expenses_search_input"),
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { searchQuery = "" },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = lang.tr("مسح", "Clear"),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    },
                    placeholder = {
                        Text(
                            text = lang.tr("ابحث في البيان أو التاريخ...", "Search description or date..."),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                )

                // Category Chips Row (48dp min touch targets)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = selectedCategory == null,
                        onClick = { selectedCategory = null },
                        label = {
                            Text(
                                lang.tr(
                                    "الكل (${WesternFormatters.formatInt(state.expenses.size)})",
                                    "All (${WesternFormatters.formatInt(state.expenses.size)})"
                                )
                            )
                        },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                    val categories = if (demo) ExpenseCategory.entries.map { it.label(lang) }
                        else state.expenses.map { it.categoryLabel(lang) }.distinct()
                    categories.forEach { label ->
                        FilterChip(
                            selected = selectedCategory == label,
                            onClick = { selectedCategory = label.takeUnless { it == selectedCategory } },
                            label = { Text(label) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // Expenses Ledger List
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (selectedCategory != null || searchQuery.isNotBlank()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = lang.tr(
                                    "نتائج التصفية (${filteredExpenses.size} سند)",
                                    "Filtered results (${filteredExpenses.size} entries)"
                                ),
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = filteredTotals,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                color = financial.debit
                            )
                        }
                    }
                }
            }

            if (filteredExpenses.isEmpty() && status == ReadStatus.READY) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 16.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Receipt,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(36.dp)
                            )
                            Text(
                                text = lang.tr("لا توجد مصاريف مطابقة للبحث", "No matching expenses found"),
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                            )
                            if (searchQuery.isNotBlank() || selectedCategory != null) {
                                OutlinedButton(
                                    onClick = {
                                        searchQuery = ""
                                        selectedCategory = null
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text(lang.tr("إعادة ضبط البحث", "Reset filters"))
                                }
                            }
                        }
                    }
                }
            } else {
                items(filteredExpenses, key = { it.id }) { expense ->
                    val isToday = shopDay != null && expense.date.startsWith(shopDay)
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("expense_row_${expense.id}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier.size(44.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = expenseCategoryIcon(expense.category),
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }

                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        text = expense.title(lang),
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = MaterialTheme.colorScheme.surfaceVariant
                                        ) {
                                            Text(
                                                text = expense.categoryLabel(lang),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                        if (expense.date.isNotEmpty()) Text(
                                            text = "• ${expense.date}",
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                        if (isToday) {
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = MaterialTheme.colorScheme.primaryContainer
                                            ) {
                                                Text(
                                                    text = lang.tr("وردية اليوم", "Today"),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = (if (expense.reversed) "" else "− ") + state.businessInfo.expenseMoney(expense.amountExact, expense.currency),
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = financial.debit
                                )
                                Text(
                                    text = if (expense.reversed) lang.tr("تم العكس", "Reversed")
                                        else expense.voucherNumber ?: lang.tr("سند #${expense.id.takeLast(4)}", "Voucher #${expense.id.takeLast(4)}"),
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            if (demo) item {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.VerifiedUser,
                            contentDescription = null,
                            tint = financial.income,
                            modifier = Modifier
                                .size(18.dp)
                                .padding(top = 2.dp)
                        )
                        Text(
                            text = lang.tr(
                                "تُخصم المصاريف النقدية فوراً من رصيد صندوق الوردية الدفتري لضمان مطابقة الجرد الفعلي عند الإغلاق وتسليم العهدة.",
                                "Cash expenses are deducted immediately from today's shift book cash to ensure exact physical reconciliation at shift close."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

// ============================================================================
// 1B. ADD OPERATING EXPENSE MODAL (ST-45 v02 Canonical)
// ============================================================================

@Composable
private fun ExpenseRecoveryDialog(
    state: TraderUiState,
    recovery: ExpenseRecovery,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onConfirmExpense: (String, ExpenseCategory, BigDecimal, String?) -> Unit
) {
    val lang = state.language
    val retry = recovery as? ExpenseRecovery.Retry
    val busy = state.isActionBusy
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(lang.tr("تأكيد المصروف السابق", "Check previous expense")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    busy -> Text(lang.tr("جارٍ التحقق من السند…", "Checking the voucher…"))
                    retry != null -> {
                        Text(lang.tr("لم نجد سندًا. راجع المصروف قبل إعادة إرساله.",
                            "No voucher found. Review this expense before sending it again."))
                        Text(retry.description, style = MaterialTheme.typography.titleMedium)
                        Text(retry.category.name(lang))
                        Text(state.businessInfo.expenseMoney(retry.amount),
                            style = MaterialTheme.typography.headlineSmall)
                    }
                    recovery == ExpenseRecovery.MissingCategory -> Text(lang.tr(
                        "لم نجد السند وتصنيف المصروف غير متاح. اطلب من صاحب المحل تفعيل التصنيف ثم تحقّق مجددًا.",
                        "No voucher found. Ask the owner to restore the expense category, then check again."))
                    else -> Text(lang.tr("تعذّر تأكيد السند. تحقّق من الاتصال والصلاحيات ثم أعد التحقق.",
                        "We couldn’t confirm the voucher. Check your connection and access, then try again."))
                }
            }
        },
        confirmButton = {
            Button(enabled = !busy, modifier = Modifier.heightIn(min = 48.dp), onClick = {
                if (retry == null) onRetry()
                else onConfirmExpense(retry.description, ExpenseCategory.OTHER, retry.amount, retry.category.id)
            }) {
                Text(if (retry == null) lang.tr("تحقّق مجددًا", "Check again") else lang.tr("أعد إرسال المصروف", "Resend expense"))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(lang.tr("إغلاق", "Close")) } }
    )
}

@Composable
fun AddExpenseDialog(
    state: TraderUiState,
    onDismiss: () -> Unit,
    onRetry: () -> Unit = {},
    onConfirmExpense: (String, ExpenseCategory, BigDecimal, String?) -> Unit
) {
    val lang = state.language
    val recovery = state.expenseRecovery
    if (recovery != null) {
        ExpenseRecoveryDialog(state, recovery, onDismiss, onRetry, onConfirmExpense)
        return
    }
    val financial = TraderTheme.financial
    var titleText by rememberSaveable { mutableStateOf("") }
    var selectedCategory by rememberSaveable { mutableStateOf(ExpenseCategory.TRANSPORT) }
    var selectedServerCategoryId by rememberSaveable(state.expenseDenialRevision) {
        mutableStateOf("")
    }
    var amountText by rememberSaveable { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }

    val parsedAmount = WesternFormatters.parseMoneyInput(amountText, state.businessInfo.defaultCurrencyMinorUnits) ?: BigDecimal.ZERO
    val demo = state.currentSession.isDemoSession
    val currency = state.businessInfo.defaultCurrency
    val categoryReady = demo || state.serverExpenseCategories.any { it.id == selectedServerCategoryId }
    val quickPresets = listOf(20, 50, 60, 100, 200)

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(16.dp),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = lang.tr("تسجيل مصروف", "Record expense"),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                )
                Text(
                    text = lang.tr("يُخصم المبلغ من الصندوق عند التأكيد.", "Confirming takes the money from the cash drawer."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Shift Context
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.PointOfSale,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (demo) lang.tr(
                                "الوردية: ${state.todayDate} • المسؤول: ${state.currentSession.name}",
                                "Shift: ${state.todayDate} • By: ${state.currentSession.name}"
                            ) else lang.tr("المسؤول: ${state.currentSession.name}", "By ${state.currentSession.name}"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Amount Field
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SelectAllNumericOutlinedTextField(
                        value = amountText,
                        onValueChange = {
                            amountText = WesternFormatters.decimalEdit(it)
                            localError = null
                        },
                        label = { Text(lang.tr("المبلغ ($currency) *", "Amount ($currency) *")) },
                        placeholder = { Text("0.00") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        textStyle = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("expense_amount_input")
                    )

                    // Quick Amount Presets (ST-45 v02)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        quickPresets.forEach { preset ->
                            val isSelected = parsedAmount.compareTo(preset.toBigDecimal()) == 0
                            FilterChip(
                                selected = isSelected,
                                onClick = {
                                    amountText = preset.toString()
                                    localError = null
                                },
                                label = { Text("$preset $currency") },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }
                }

                // Description Field
                OutlinedTextField(
                    value = titleText,
                    onValueChange = {
                        titleText = it
                        localError = null
                    },
                    label = { Text(lang.tr("بيان المصروف (السبب) *", "Description (Reason) *")) },
                    placeholder = {
                        Text(
                            lang.tr(
                                "مثال: شحن بضاعة، أكياس تعبئة، ضيافة المحل...",
                                "e.g. Shipping goods, packaging, hospitality..."
                            )
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("expense_title_input")
                )

                // Category Selection
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = lang.tr("تصنيف المصروف *", "Expense Category *"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (state.serverExpenseCategories.isNotEmpty()) {
                            state.serverExpenseCategories.forEach { serverCat ->
                                FilterChip(
                                    selected = selectedServerCategoryId == serverCat.id,
                                    onClick = {
                                        selectedServerCategoryId = serverCat.id
                                        val enumMatch = ExpenseCategory.entries.firstOrNull {
                                            serverCat.name(lang).contains(it.name, ignoreCase = true)
                                        }
                                        if (enumMatch != null) selectedCategory = enumMatch
                                    },
                                    label = { Text(serverCat.name(lang)) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                )
                            }
                        } else if (!demo) {
                            when (state.expenseCategoryStatus) {
                                ReadStatus.FAILED -> TextButton(onClick = onRetry) {
                                    Text(lang.tr("تعذر تحميل التصنيفات. إعادة المحاولة", "Categories unavailable. Retry"))
                                }
                                ReadStatus.READY -> Text(lang.tr("أضف تصنيفًا نشطًا من الموقع أولاً", "Add an active category on the web first."))
                                else -> Text(lang.tr("جارٍ تحميل التصنيفات…", "Loading categories…"))
                            }
                        } else {
                            ExpenseCategory.entries.forEach { cat ->
                                FilterChip(
                                    selected = selectedCategory == cat,
                                    onClick = { selectedCategory = cat },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = expenseCategoryIcon(cat),
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    },
                                    label = { Text(cat.label(lang)) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                )
                            }
                        }
                    }
                }

                if (demo) Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = lang.tr("الرصيد الدفتري الحالي بالصندوق:", "Current drawer book cash:"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = StitchBidiUtils.formatIls(state.expectedBookCashIls),
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                            )
                        }

                        if (parsedAmount > BigDecimal.ZERO) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = lang.tr("المبلغ المخصوم الآن:", "Amount deducted:"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = financial.debit
                                )
                                Text(
                                    text = "- " + state.businessInfo.expenseMoney(parsedAmount),
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                    color = financial.debit
                                )
                            }

                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = lang.tr("الرصيد الدفتري بعد الصرف:", "Drawer cash after deduction:"),
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold)
                                )
                                Text(
                                    text = StitchBidiUtils.formatIls(BigDecimal.valueOf(state.expectedBookCashIls).subtract(parsedAmount)),
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }

                if (localError != null) {
                    Text(
                        text = localError!!,
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                        color = financial.debit
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = categoryReady && !state.isActionBusy,
                onClick = {
                    when {
                        titleText.trim().isEmpty() -> {
                            localError = lang.tr("يرجى كتابة بيان المصروف", "Please enter an expense description")
                        }
                        ExpenseEntry.descriptionTooLong(titleText) -> {
                            localError = lang.tr("اختصر البيان إلى 2000 حرف أو أقل.", "Use 2,000 characters or fewer for the description.")
                        }
                        parsedAmount <= BigDecimal.ZERO -> {
                            localError = lang.tr("يرجى إدخال مبلغ صحيح أكبر من صفر", "Please enter a valid amount greater than zero")
                        }
                        else -> {
                            onConfirmExpense(titleText.trim(), selectedCategory, parsedAmount, selectedServerCategoryId.ifBlank { null })
                        }
                    }
                },
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("confirm_add_expense_button")
            ) {
                Text(
                    text = if (parsedAmount > BigDecimal.ZERO) {
                        lang.tr(
                            "تأكيد صرف ${state.businessInfo.expenseMoney(parsedAmount)}",
                            "Confirm ${state.businessInfo.expenseMoney(parsedAmount)}"
                        )
                    } else {
                        lang.tr("تأكيد الصرف", "Confirm Disbursement")
                    },
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(lang.tr("إلغاء", "Cancel"))
            }
        }
    )
}

// ============================================================================
// 2a. SHIFT CLOSE COUNT & RECONCILIATION DIALOG
// ============================================================================

@Composable
fun ShiftCloseDialog(
    state: TraderUiState,
    onDismiss: () -> Unit,
    onConfirmClose: (countedCashText: String, notes: String?) -> Unit,
    onUpdateCountedCash: (String) -> Unit = {},
    onUpdateNotes: (String) -> Unit = {}
) {
    if (state.isScopeInvalidated || state.reportAccessDenied || !state.currentSession.canViewReports()) return
    val lang = state.language
    val financial = TraderTheme.financial
    val isSubmitting = state.isShiftCloseSubmitting
    val isRecovering = state.isShiftCloseRecovering
    val isReadOnly = isSubmitting || isRecovering
    val serverError = state.shiftCloseError ?: state.countFeedback?.message(lang)
    val isDemo = state.currentSession.isDemoSession

    val original = state.activeShiftCloseDraft.takeIf { isRecovering }
    val liveShift = state.shiftCloseReview ?: state.liveShiftSummary
    val currency = original?.get("currency")?.asString() ?: liveShift?.currency ?: "ILS"
    val minorUnits = original?.get("currency_minor_units")?.asInt() ?: liveShift?.currencyMinorUnits ?: 2
    val action = if (isRecovering) lang.tr("تحقّق من العدّ", "Check count")
        else lang.tr("تسجيل جرد النقد", "Record Cash Count")

    val expectedCashDisplay = when {
        !isDemo -> liveShift?.expectedCash?.let { "${WesternFormatters.formatNumber(it)} $currency" } ?: "—"
        else -> StitchBidiUtils.formatIls(state.expectedBookCashIls)
    }

    // The form provider survives dismissal. A new count must never restore the previous cash or notes.
    var localInput by remember(state.draftShiftCloseOperationId, isRecovering) { mutableStateOf(state.shiftCloseCountedCashInput) }
    var localNotes by remember(state.draftShiftCloseOperationId, isRecovering) { mutableStateOf(state.shiftCloseNotesInput) }
    var localValidationError by remember(state.draftShiftCloseOperationId, isRecovering) { mutableStateOf<String?>(null) }

    LaunchedEffect(state.shiftCloseCountedCashInput) {
        if (state.shiftCloseCountedCashInput.isNotBlank()) {
            localInput = state.shiftCloseCountedCashInput
        }
    }
    LaunchedEffect(state.shiftCloseNotesInput) {
        if (state.shiftCloseNotesInput.isNotBlank()) {
            localNotes = state.shiftCloseNotesInput
        }
    }

    AlertDialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        shape = RoundedCornerShape(16.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = action,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                StitchBadge(
                    text = currency,
                    tone = StitchBadgeTone.PRIMARY
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Recovering in-flight banner
                if (isRecovering) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("shift_close_recovering_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = lang.tr(
                                    "تحقّق من العدّ السابق. لن يُسجّل عدّ جديد.",
                                    "Check the previous count. This won’t record a new count."
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        }
                    }
                    state.savedCountLabel()?.let { label ->
                        Text(label, Modifier.testTag("shift_close_saved_context"),
                            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    }
                }

                // Today's book balance can refer to a different date or drawer.
                if (!isRecovering) Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = financial.incomeContainer.copy(alpha = 0.5f),
                    border = BorderStroke(1.dp, financial.income.copy(alpha = 0.3f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = lang.tr("النقد المتوقع دفترياً بالدرج", "Expected Book Cash"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = expectedCashDisplay,
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = financial.income,
                                modifier = Modifier.testTag("shift_close_dialog_expected_cash")
                            )
                        }
                        if (isDemo) {
                            OutlinedButton(
                                onClick = {
                                    val bookCashStr = WesternFormatters.formatNumber(state.expectedBookCashIls).removeSuffix(".00")
                                    localInput = bookCashStr
                                    onUpdateCountedCash(bookCashStr)
                                    localValidationError = null
                                },
                                shape = RoundedCornerShape(8.dp),
                                enabled = !isReadOnly,
                                modifier = Modifier
                                    .heightIn(min = 40.dp)
                                    .testTag("shift_close_match_book_button")
                            ) {
                                Text(
                                    text = lang.tr("مطابقة الدفتري", "Match Book"),
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium)
                                )
                            }
                        }
                    }
                }

                if (isRecovering) {
                    // Show the exact saved strings used by Check count, without editor limits or rounding.
                    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                        ReportLine(
                            lang.tr("النقد المعدود", "Counted cash"),
                            "\u2066${state.shiftCloseCountedCashInput} $currency\u2069",
                            "shift_close_saved_cash"
                        )
                        val notes = state.shiftCloseNotesInput
                        ReportLine(
                            lang.tr("ملاحظات العدّ", "Count notes"),
                            if (cashCountNotes(notes) == null) "—" else notes,
                            "shift_close_saved_notes"
                        )
                    }
                } else {
                    // Counted Cash Input Field
                    SelectAllNumericOutlinedTextField(
                        value = localInput,
                        onValueChange = { raw ->
                            val sanitized = WesternFormatters.decimalEdit(raw)
                            localInput = sanitized
                            onUpdateCountedCash(sanitized)
                            localValidationError = null
                        },
                        label = {
                            Text(
                                lang.tr(
                                    "النقد الفعلي المعدود بالدرج ($currency) *",
                                    "Actual Counted Cash ($currency) *"
                                )
                            )
                        },
                        placeholder = { Text("0.00") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        enabled = !isReadOnly,
                        isError = localValidationError != null || serverError != null,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("shift_close_counted_cash_input")
                    )

                    // Notes Input Field
                    OutlinedTextField(
                        value = localNotes,
                        onValueChange = {
                            localNotes = it
                            onUpdateNotes(it)
                        },
                        label = { Text(lang.tr("ملاحظات العدّ (اختياري)", "Count notes (optional)")) },
                        placeholder = { Text(lang.tr("أي ملاحظات بخصوص الجرد أو الفروقات...", "Notes on count or variance...")) },
                        maxLines = 3,
                        enabled = !isReadOnly,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("shift_close_notes_input")
                    )
                }

                // Error Message Banner (truthful server error or local validation)
                val displayedError = localValidationError ?: serverError
                if (!displayedError.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.8f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("shift_close_dialog_error")
                            .semantics { liveRegion = LiveRegionMode.Polite }
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.WarningAmber,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = displayedError,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (isRecovering) {
                        // The immutable original is validated against Room, independent of today's edit limits.
                        onConfirmClose(state.shiftCloseCountedCashInput, state.shiftCloseNotesInput)
                        return@Button
                    }
                    val raw = localInput.trim()
                    if (raw.isEmpty()) {
                        localValidationError = lang.tr("يرجى إدخال المبلغ الفعلي بالدرج", "Please enter counted cash in drawer")
                        return@Button
                    }
                    val parsed = WesternFormatters.enteredDecimal(raw)
                    if (parsed == null) {
                        localValidationError = lang.tr("المبلغ المدخل غير صالح", "Invalid cash amount")
                        return@Button
                    }
                    if (parsed.signum() < 0) {
                        localValidationError = lang.tr("لا يمكن أن يكون المبلغ سالباً", "Counted cash cannot be negative")
                        return@Button
                    }
                    if (parsed.scale() > minorUnits) {
                        localValidationError = lang.tr(
                            "دقة المبلغ تتجاوز الحد المسموح ($minorUnits خانات)",
                            "Counted cash precision exceeds $minorUnits decimal places"
                        )
                        return@Button
                    }
                    if (localNotes.length > 1000) {
                        localValidationError = lang.tr("الملاحظات تتجاوز 1000 حرف", "Notes exceed 1000 characters")
                        return@Button
                    }
                    onConfirmClose(raw, localNotes.ifEmpty { null })
                },
                enabled = !isSubmitting,
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("confirm_shift_close_button")
            ) {
                if (isSubmitting) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .size(18.dp)
                            .testTag("shift_close_progress"),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(
                    text = when {
                        !isSubmitting -> action
                        isRecovering -> lang.tr("جارٍ التحقّق…", "Checking…")
                        else -> lang.tr("جاري الحفظ...", "Saving...")
                    },
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isSubmitting,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("cancel_shift_close_button")
            ) {
                Text(lang.tr("إلغاء", "Cancel"))
            }
        }
    )
}

@Composable
internal fun DemoReports(
    state: TraderUiState,
    onUpdateOpeningCash: (Double) -> Unit,
    onUpdateCountedCashText: (String) -> Unit,
    onToggleShiftClose: (Boolean) -> Unit
) {
    val lang = state.language
    val financial = TraderTheme.financial
    LazyColumn(
        Modifier.fillMaxSize().testTag("financial_reports_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            ReportSection(lang.tr("تقرير تجريبي", "Demo report"), state.todayDate) {
                ReportLine(lang.tr("مبيعات اليوم", "Today’s sales"), StitchBidiUtils.formatIls(state.todaySalesTotalIls), "reports_today_sales_total")
                ReportLine(lang.tr("فواتير اليوم", "Invoices today"), state.todayInvoiceCount.toString())
                ReportLine(lang.tr("مبيعات نقدية", "Cash sales"), StitchBidiUtils.formatIls(state.shiftCashSalesIls))
                ReportLine(lang.tr("قبض من زبائن", "Customer collections"), StitchBidiUtils.formatIls(state.shiftCustomerCollectionsIls))
                ReportLine(lang.tr("دفع لمورّدين", "Supplier payments"), StitchBidiUtils.formatIls(state.shiftSupplierDisbursementsIls))
                ReportLine(lang.tr("الرصيد الدفتري للصندوق", "Expected cash in drawer"), StitchBidiUtils.formatIls(state.expectedBookCashIls), "expected_drawer_cash_value")
            }
        }
        item {
            val variance = state.shiftCashVarianceIls
            Card(
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("shift_physical_count_variance_card")
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = lang.tr(
                            "جرد الصندوق الفعلي ومطابقة الوردية",
                            "Physical Cash Count & Shift Reconciliation"
                        ),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                    )
                    Text(
                        text = lang.tr(
                            "أدخل النقد الموجود فعلياً بالدرج للتحقق من تطابق الرصيد الدفتري مع الأوراق النقدية قبل تسليم الوردية.",
                            "Enter the actual physically counted cash in the drawer to verify against book cash before shift handover."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    // Opening Float Preset Chips (ST-42)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = lang.tr("عهدة افتتاح الوردية:", "Opening Float:"),
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(250.0, 350.0, 500.0).forEach { floatAmt ->
                                val isSel = abs(state.startingDrawerCashIls - floatAmt) < 0.01
                                FilterChip(
                                    selected = isSel,
                                    onClick = { onUpdateOpeningCash(floatAmt) },
                                    label = { Text("${floatAmt.toInt()} ₪") },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("shift_opening_preset_${floatAmt.toInt()}")
                                )
                            }
                        }
                    }

                    // Physical Cash Count Input Field (ST-43)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SelectAllNumericOutlinedTextField(
                            value = state.countedPhysicalCashText,
                            onValueChange = onUpdateCountedCashText,
                            label = {
                                Text(
                                    lang.tr(
                                        "الجرد الفعلي النقدي بالدرج (₪)",
                                        "Actual Counted Cash in Drawer (₪)"
                                    )
                                )
                            },
                            placeholder = { Text(WesternFormatters.formatNumber(state.expectedBookCashIls)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("shift_counted_cash_input")
                        )
                        OutlinedButton(
                            onClick = {
                                onUpdateCountedCashText(
                                    WesternFormatters.formatNumber(state.expectedBookCashIls).removeSuffix(".00")
                                )
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("match_expected_cash_button")
                        ) {
                            Text(
                                text = lang.tr("مطابق للدفتري", "Match Book"),
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold)
                            )
                        }
                    }

                    // Quick Cash Addition Chips (ST-43)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(20, 50, 100, 200).forEach { bill ->
                            FilterChip(
                                selected = false,
                                onClick = {
                                    val current = state.countedPhysicalCashIls ?: 0.0
                                    val next = current + bill
                                    onUpdateCountedCashText(WesternFormatters.formatNumber(next).removeSuffix(".00"))
                                },
                                label = { Text("+$bill ₪") },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }

                    // Variance Banner (ST-43 v02: مطابق تماماً / عجز / فائض)
                    if (variance != null) {
                        val isExact = abs(variance) < 0.005
                        val isSurplus = variance > 0.005
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = when {
                                isExact -> financial.incomeContainer
                                isSurplus -> financial.warningContainer
                                else -> financial.debitContainer
                            },
                            border = BorderStroke(
                                1.dp,
                                when {
                                    isExact -> financial.income.copy(alpha = 0.35f)
                                    isSurplus -> financial.warning.copy(alpha = 0.35f)
                                    else -> financial.debit.copy(alpha = 0.35f)
                                }
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isExact) Icons.Default.CheckCircle else Icons.Default.WarningAmber,
                                        contentDescription = null,
                                        tint = when {
                                            isExact -> financial.income
                                            isSurplus -> financial.warning
                                            else -> financial.debit
                                        },
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = lang.tr(
                                            "الفارق (الفعلي - الدفتري):",
                                            "Variance (Counted - Book):"
                                        ),
                                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
                                    )
                                }
                                Text(
                                    text = when {
                                        isExact -> lang.tr("مطابق تماماً (0.00 ₪)", "Exact Match (0.00 ₪)")
                                        isSurplus -> "+ " + StitchBidiUtils.formatIls(variance)
                                        else -> StitchBidiUtils.formatIls(variance)
                                    },
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    color = when {
                                        isExact -> financial.income
                                        isSurplus -> financial.warning
                                        else -> financial.debit
                                    },
                                    modifier = Modifier.testTag("shift_cash_variance_text")
                                )
                            }
                        }
                    }

                    // Shift Closing Action
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (state.isShiftClosedPreview) {
                                    lang.tr(
                                        "حالة الوردية: مغلقة مؤقتاً (${state.shiftClosedTimestamp ?: ""})",
                                        "Shift Status: Closed (${state.shiftClosedTimestamp ?: ""})"
                                    )
                                } else {
                                    lang.tr(
                                        "حالة الوردية: مفتوحة وتستقبل العمليات",
                                        "Shift Status: Open and active"
                                    )
                                },
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                color = if (state.isShiftClosedPreview) financial.warning else financial.income,
                                modifier = Modifier.testTag("shift_close_status_text")
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        OutlinedButton(
                            onClick = { onToggleShiftClose(!state.isShiftClosedPreview) },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("toggle_shift_close_button")
                        ) {
                            Text(
                                text = if (state.isShiftClosedPreview) {
                                    lang.tr("إعادة فتح المعاينة", "Reopen Shift")
                                } else {
                                    lang.tr("معاينة إغلاق الوردية", "Preview Shift Close")
                                },
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold)
                            )
                        }
                    }
                }
            }
        }
        item {
            ReportSection(lang.tr("الذمم القائمة", "Outstanding balances")) {
                ReportLine(lang.tr("لنا على الزبائن", "Customers owe us"), StitchBidiUtils.formatIls(state.totalCustomerDebtsIls), "reports_customer_receivables")
                ReportLine(lang.tr("علينا للمورّدين", "We owe suppliers"), StitchBidiUtils.formatIls(state.totalSupplierPayablesIls), "reports_supplier_payables")
            }
        }
    }
}

// Production maps unknown role labels to cashier and repeats the business as the branch.
// Only demo users have a role and branch suitable for display here.
@Composable
private fun BusinessDetails(state: TraderUiState, showContacts: Boolean) {
    val lang = state.language
    val business = state.businessInfo
    val session = state.currentSession
    val name = business.name(lang)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(Icons.Default.Storefront, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Text(
            text = name.ifBlank { lang.tr("اسم المتجر غير متاح", "Business name unavailable") },
            style = MaterialTheme.typography.titleMedium
        )
    }
    val branch = session.branch(lang)
    if (session.isDemoSession && branch.isNotBlank() && branch != name) {
        Text(branch, style = MaterialTheme.typography.bodyMedium)
    }
    val code = business.defaultCurrency.trim()
    val currency = if (code.isEmpty()) lang.tr("غير متاحة", "Unavailable") else "\u2066$code\u2069"
    Text(
        text = lang.tr("العملة الأساسية", "Base currency") + " · " + currency,
        modifier = Modifier.fillMaxWidth(),
        style = MaterialTheme.typography.bodyLarge
    )
    if (showContacts && business.phone.isNotBlank()) {
        Text(
            text = lang.tr("الهاتف", "Phone") + " · \u2066${business.phone}\u2069",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.testTag("settings_phone_text")
        )
    }
    if (showContacts && business.taxNumber.isNotBlank()) {
        Text(
            text = lang.tr("الرقم الضريبي", "Tax ID") + " · \u2066${business.taxNumber}\u2069",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.testTag("settings_tax_id_text")
        )
    }
}

@Composable
private fun AppVersion(lang: AppLanguage) {
    Text(
        text = lang.tr("إصدار التطبيق", "App version") +
            " \u2066${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\u2069",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

// ============================================================================
// 3. USER PROFILE / MY ACCOUNT EXPERIENCE (ST-46 v02 Canonical)
// ============================================================================

@Composable
fun UserProfileScreen(
    state: TraderUiState,
    onSwitchUser: (UserSession) -> Unit,
    onSignOut: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null
) {
    val lang = state.language
    val session = state.currentSession
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("user_profile_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            StitchCard(modifier = Modifier.testTag("profile_security_session_preview_card")) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.isScopeInvalidated) {
                        Text(lang.tr("يرجى تسجيل الدخول مجدداً.", "Please sign in again."))
                    } else {
                        Text(
                            text = if (session.isDemoSession) lang.tr("حساب تجريبي", "Demo account")
                                else lang.tr("الحساب الحالي", "Signed in as"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = session.name.ifBlank { lang.tr("الاسم غير متاح", "Name unavailable") },
                            style = MaterialTheme.typography.titleLarge
                        )
                        if (session.isDemoSession) {
                            StitchBadge(text = session.role.label(lang))
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        BusinessDetails(state, showContacts = false)
                    }
                }
            }
        }

        if (session.isDemoSession && !state.isScopeInvalidated) item {
            var expanded by rememberSaveable { mutableStateOf(false) }
            StitchCard(contentPadding = PaddingValues(8.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = { expanded = !expanded },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Default.SwitchAccount, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (expanded) lang.tr("إخفاء المستخدمين التجريبيين", "Hide demo users")
                                else lang.tr("تبديل المستخدم التجريبي", "Switch demo user"),
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                    if (expanded) {
                        Column(Modifier.testTag("demo_role_switcher_card")) {
                            state.availableUsers.filter { it.isDemoSession }.forEach { user ->
                                FilterChip(
                                    selected = session.id == user.id,
                                    onClick = { onSwitchUser(user) },
                                    label = { Text("${user.name} (${user.role.label(lang)})") },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("switch_role_${user.id}")
                                )
                            }
                        }
                    }
                }
            }
        }
        if (!state.isScopeInvalidated && onOpenSettings != null) item {
            TextButton(
                onClick = onOpenSettings,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("profile_open_settings")
            ) { Text(lang.tr("إعدادات المتجر", "Store settings")) }
        }
        if (!session.isDemoSession && !state.isScopeInvalidated && onSignOut != null) item {
            ProfileSignOut(state, onSignOut)
        }
        item { AppVersion(lang) }
    }
}

@Composable
private fun ProfileSignOut(state: TraderUiState, onSignOut: () -> Unit) {
    val lang = state.language
    val busy = state.isSubmittingSale || state.isActionBusy || state.isOfflineSyncing || state.isResumingDraft ||
        state.isSupplierPaymentSubmitting || state.isCustomerPaymentSubmitting ||
        state.isShiftCloseSubmitting || state.submittingPurchaseFormId != null
    var confirming by remember(state.currentSession) { mutableStateOf(false) }
    val label = lang.tr("تسجيل الخروج", "Sign out")
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedButton(
            onClick = { confirming = true },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("profile_sign_out")
        ) { Text(label) }
        if (busy) {
            Text(
                lang.tr("انتظر انتهاء العملية ثم سجّل الخروج.", "Wait for the current action to finish before signing out."),
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            text = {
                // Scroll the heading with the warnings so the actions stay reachable in short windows.
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        lang.tr("تسجيل الخروج من هذا الجهاز؟", "Sign out on this device?"),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.semantics { heading() }
                    )
                    if (state.savedDrafts.isNotEmpty()) {
                        val count = "\u2066${state.savedDrafts.size}\u2069"
                        Text(lang.tr(
                            "ستفقد مسودات البيع المحفوظة في هذه الجلسة ($count).",
                            "Saved sale drafts from this session ($count) will be lost."
                        ), fontWeight = FontWeight.Bold)
                    }
                    Text(if (state.basket.isNotEmpty() && !state.isPaymentUnverifiedHold) {
                        lang.tr("ستفقد السلة الحالية وأي تعديلات غير محفوظة.", "Your current basket and unsaved edits will be lost.")
                    } else {
                        lang.tr("ستفقد أي تعديلات غير محفوظة.", "Any unsaved edits will be lost.")
                    })
                    val pending = state.offlineQueue?.count ?: 0
                    if (state.offlineQueueUnavailable) {
                        Text(lang.tr("تعذّر التحقق من المبيعات المعلّقة.", "Could not check pending sales."))
                    } else if (pending > 0) {
                        val count = "\u2066$pending\u2069"
                        Text(lang.tr(
                            "ستبقى المبيعات المعلّقة ($count) على هذا الجهاز.",
                            "Pending sales ($count) will stay on this device."
                        ))
                    }
                    if (state.isPaymentUnverifiedHold) {
                        Text(lang.tr("تحقّق من البيع السابق ولا تسجّله مرة أخرى.", "Check the previous sale. Do not enter it again."))
                    }
                    if (state.isPaymentUnverifiedHold || state.offlineQueueUnavailable || pending > 0) {
                        Text(lang.tr(
                            "لمراجعة المبيعات، سجّل الدخول مجددًا بنفس الحساب والمتجر.",
                            "Sign back in to the same account and store to review sales."
                        ))
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { confirming = false },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("profile_sign_out_cancel")
                ) {
                    Text(lang.tr("إلغاء", "Cancel"))
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (confirming && !busy) {
                            confirming = false
                            onSignOut()
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("profile_sign_out_confirm")
                ) { Text(label) }
            }
        )
    }
}

// ============================================================================
// 4. BUSINESS SETTINGS & SYSTEM LIMITATIONS (ST-47, ST-48, ST-51 v02)
// ============================================================================

@Composable
fun BusinessSettingsScreen(
    state: TraderUiState,
    onToggleLanguage: () -> Unit,
    onToggleTheme: () -> Unit,
    onOpenPrinterSheet: () -> Unit = {},
    onResetDemoData: (() -> Unit)? = null
) {
    val lang = state.language
    val session = state.currentSession
    val financial = TraderTheme.financial
    var showResetDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("business_settings_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            StitchCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.isScopeInvalidated) {
                        Text(lang.tr("يرجى تسجيل الدخول مجدداً.", "Please sign in again."))
                    } else {
                        BusinessDetails(state, showContacts = true)
                    }
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = lang.tr("العرض على هذا الجهاز", "Display on this device"),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
                StitchCard(contentPadding = PaddingValues(0.dp)) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_theme_chip")
                                .toggleable(
                                    value = state.isDarkTheme,
                                    role = Role.Switch,
                                    onValueChange = { onToggleTheme() }
                                )
                                .heightIn(min = 48.dp)
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (state.isDarkTheme) Icons.Default.DarkMode else Icons.Default.LightMode,
                                contentDescription = null
                            )
                            Text(
                                text = lang.tr("الوضع الداكن", "Dark mode"),
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyLarge
                            )
                            Switch(checked = state.isDarkTheme, onCheckedChange = null)
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_language_chip")
                                .clickable(role = Role.Button, onClick = onToggleLanguage)
                                .heightIn(min = 48.dp)
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Language, contentDescription = null)
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = lang.tr("لغة التطبيق · العربية", "App language · English"),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = lang.tr("تبديل إلى الإنجليزية", "Switch to Arabic"),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        }

        // Only the demo has a printer simulator.
        if (session.isDemoSession) item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = lang.tr("إعدادات الطباعة والعتاد", "Printing & Hardware"),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenPrinterSheet)
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                            .testTag("settings_open_printer_button"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.size(40.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.Print,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = lang.tr("إعدادات الطابعة الحرارية", "Thermal Printer Setup"),
                                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = if (state.connectedPrinter != null) Icons.Default.BluetoothConnected else Icons.Default.Bluetooth,
                                        contentDescription = null,
                                        tint = if (state.connectedPrinter != null) financial.income else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = (state.connectedPrinter?.let {
                                            lang.tr("محاكاة: ${it.name}", "Simulated: ${it.name}")
                                        } ?: lang.tr("طابعة البلوتوث الافتراضية (محاكاة)", "Default Bluetooth Printer (Simulated)")) +
                                            " • ${state.receiptPaperWidthMm}mm",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }

        item {
            StitchCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    AppVersion(lang)

                    if (onResetDemoData != null) {
                        OutlinedButton(
                            onClick = { showResetDialog = true },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            ),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = lang.tr("إعادة ضبط البيانات المحلية", "Reset Local Session Data"),
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                            )
                        }
                    }
                }
            }
        }
    }

    // Confirmation Dialog for In-Memory Reset (ST-51 v02)
    if (showResetDialog && onResetDemoData != null) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            shape = RoundedCornerShape(16.dp),
            title = {
                Text(
                    text = lang.tr("تأكيد إعادة ضبط البيانات المحلية", "Confirm Local Session Reset"),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                )
            },
            text = {
                Text(
                    text = lang.tr(
                        "سيؤدي هذا الإجراء إلى مسح العمليات المخزنة محلياً للجلسة الحالية وإعادة تهيئة السجلات.",
                        "This action will clear locally stored transactions for the current session and reinitialize records."
                    ),
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showResetDialog = false
                        onResetDemoData()
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(lang.tr("تأكيد التصفير", "Confirm Reset"))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showResetDialog = false },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(lang.tr("إلغاء", "Cancel"))
                }
            }
        )
    }
}
