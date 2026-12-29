package com.example.ui.screens

import com.example.ui.components.TraderDialog
import com.example.ui.components.StitchPrimaryButton
import com.example.ui.components.StitchTonalButton
import com.example.ui.components.TraderField
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.CatalogCreation
import com.example.data.mobile.readclient.BootstrapUnit
import com.example.model.*
import com.example.viewmodel.CatalogEntry
import com.example.viewmodel.CatalogForm
import java.math.BigDecimal
import kotlinx.coroutines.CancellationException

@Composable
internal fun CreateCatalogProductDialog(
    lang: AppLanguage,
    session: UserSession,
    currency: String,
    units: List<BootstrapUnit>,
    busy: Boolean,
    loadPending: suspend () -> CatalogCreation?,
    submit: (CatalogCreation) -> Unit,
    form: CatalogForm,
    onEdit: (CatalogEntry) -> Unit,
    onDismiss: () -> Unit
) {
    if (session.isDemoSession || !session.canEditProducts()) return
    var pending by remember(session, form) { mutableStateOf<CatalogCreation?>(null) }
    var checking by remember(session, form) { mutableStateOf(true) }
    var unavailable by remember(session, form) { mutableStateOf(false) }
    var retry by remember(session, form) { mutableIntStateOf(0) }
    val failure by form.failure.collectAsState()
    var error by remember(session, form, failure) { mutableStateOf(failure) }
    var validate by remember(session, form) { mutableStateOf(false) }
    var entry by remember(session, form) { mutableStateOf(form.entry) }
    var picker by remember(session, form) { mutableStateOf(false) }
    val scroll = rememberScrollState()
    fun edit(next: CatalogEntry) {
        if (pending != null || checking || busy) return
        entry = next
        error = null
        onEdit(next)
    }
    val ar = entry.ar
    val en = entry.en
    val barcode = entry.barcode
    val costText = entry.cost
    val priceText = entry.price
    val selected = if (entry.unitId == null) units.singleOrNull() else units.singleOrNull { it.id == entry.unitId }
    LaunchedEffect(session, form, retry, failure) {
        checking = true
        unavailable = false
        try {
            val saved = loadPending()
            // A stale retry that disappeared elsewhere is not permission to resubmit the same details.
            val reviewedKey = pending?.pendingKey ?: failure?.pendingKey
            val rejected = failure?.rejected == true && failure?.pendingKey == reviewedKey
            if (saved == null && reviewedKey != null && !rejected) {
                unavailable = true
            } else {
                pending = saved
                if (saved != null) entry = CatalogEntry(saved)
                else if (rejected) entry = form.entry
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            unavailable = true
        } finally {
            checking = false
        }
    }
    val editable = !checking && !busy && pending == null && !unavailable
    val price = catalogAmount(priceText)
    val cost = costText.takeIf { session.canViewCost() }?.let(::catalogAmount)
    val badCost = session.canViewCost() && costText.isNotBlank() && cost == null
    val missingName = ar.isBlank() && en.isBlank()
    val missingUnit = pending == null && units.isEmpty()
    LaunchedEffect(checking, error, validate) {
        if (!checking && (error != null || (validate && (missingName || selected == null)))) scroll.scrollTo(0)
    }
    val amountHint = lang.tr("أدخل مبلغاً موجباً أو صفراً بمنزلتين عشريتين كحد أقصى", "Enter zero or more, with up to two decimal places")
    TraderDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        modifier = Modifier.imePadding().testTag("catalog_create"),
        title = { Text(if (pending != null) lang.tr("راجع الصنف المحفوظ", "Review saved product")
            else lang.tr("إضافة صنف", "Add product")) },
        text = {
            Column(Modifier.verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (checking) LinearProgressIndicator(Modifier.fillMaxWidth())
                else if (unavailable || missingUnit) {
                    Text(if (unavailable) lang.tr("تعذّر فتح الطلب السابق. تحقّق من الصلاحيات وأعد المحاولة.",
                        "Couldn’t open the previous request. Check access and try again.")
                        else lang.tr("وحدة البيع غير متاحة. حدّث دليل الوحدات أولاً.",
                            "Sale unit unavailable. Refresh the units first."))
                } else {
                    if (pending != null) Text(lang.tr(
                        "لم نتأكد من الحفظ. سنعيد الطلب نفسه بالمرجع نفسه.",
                        "Saving is unconfirmed. Retry uses the same details and reference."
                    ), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    else if (error?.rejected == true) Text(lang.tr(
                        "لم يُحفظ الصنف. راجع الاسم والباركود والوحدة ثم احفظه من جديد.",
                        "Product wasn’t created. Check the name, barcode and unit, then save again."
                    ), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
                    else if (error != null) Text(lang.tr("تعذّر الحفظ. راجع الاسم والباركود وأعد المحاولة.",
                        "Couldn’t save. Check the name and barcode, then try again."),
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
                    val arabic = lang == AppLanguage.AR
                    TraderField(
                        if (arabic) ar else en,
                        { if (it.length <= 255) { edit(if (arabic) entry.copy(ar = it) else entry.copy(en = it)) } },
                        Modifier.fillMaxWidth().testTag("catalog_create_name"), enabled = editable,
                        label = { Text(lang.tr("اسم الصنف", "Product name")) }, singleLine = true,
                        isError = validate && missingName
                    )
                    if (validate && missingName) Text(lang.tr("أدخل اسماً", "Enter a name"), color = MaterialTheme.colorScheme.error)
                    if (units.size == 1 && selected != null && pending == null) {
                        Text(lang.tr("وحدة البيع", "Sale unit") + " · ${selected.name} · \u2066${selected.code}\u2069",
                            Modifier.testTag("catalog_create_unit"),
                            style = MaterialTheme.typography.bodyLarge)
                    } else Box {
                        StitchTonalButton(onClick = { picker = true }, enabled = editable && (units.size > 1 || selected == null),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("catalog_create_unit")) {
                            Text(selected?.let { it.name + " · \u2066" + it.code + "\u2069" }
                                ?: if (pending != null) lang.tr("وحدة الطلب الأصلي لم تعد متاحة", "Original unit no longer listed")
                                else lang.tr("اختر وحدة البيع", "Choose sale unit"))
                        }
                        DropdownMenu(expanded = picker, onDismissRequest = { picker = false }) {
                            units.forEach { unit ->
                                DropdownMenuItem(text = { Text(unit.name + " · \u2066" + unit.code + "\u2069") },
                                    onClick = { edit(entry.copy(unitId = unit.id)); picker = false })
                            }
                        }
                    }
                    if (validate && selected == null && pending == null) Text(lang.tr("اختر الوحدة", "Select a unit"), color = MaterialTheme.colorScheme.error)
                    TraderField(priceText, { edit(entry.copy(price = it)) }, Modifier.fillMaxWidth().testTag("catalog_create_price"),
                        enabled = editable, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true,
                        label = { Text(lang.tr("سعر البيع", "Sale price") + " \u2066$currency\u2069") }, isError = validate && price == null)
                    if (validate && price == null) Text(amountHint, color = MaterialTheme.colorScheme.error)
                    TraderField(barcode, { if (it.length <= 128) edit(entry.copy(barcode = it)) }, Modifier.fillMaxWidth().testTag("catalog_create_barcode"),
                        enabled = editable, label = { Text(lang.tr("الباركود (اختياري)", "Barcode (optional)")) }, singleLine = true)
                    if (session.canViewCost()) {
                        TraderField(costText, { edit(entry.copy(cost = it)) }, Modifier.fillMaxWidth().testTag("catalog_create_cost"),
                            enabled = editable, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true,
                            label = { Text(lang.tr("التكلفة (اختياري)", "Cost (optional)") + " \u2066$currency\u2069") }, isError = validate && badCost)
                        if (validate && badCost) Text(amountHint, color = MaterialTheme.colorScheme.error)
                    }
                    TraderField(if (arabic) en else ar,
                        { if (it.length <= 255) { edit(if (arabic) entry.copy(en = it) else entry.copy(ar = it)) } },
                        Modifier.fillMaxWidth(), enabled = editable, singleLine = true,
                        label = { Text(lang.tr("الاسم بالإنجليزية (اختياري)", "Arabic name (optional)")) })
                    Text(lang.tr("يُحفظ الصنف بلا مخزون. سجّل البضاعة عند استلامها.",
                        "Starts with no stock. Record goods when you receive them."))
                }
            }
        },
        confirmButton = {
            if (unavailable) TextButton(onClick = { retry++ }) { Text(lang.tr("أعد المحاولة", "Try again")) }
            else if (!missingUnit && !checking) StitchPrimaryButton(
                onClick = {
                    validate = true
                    val unitId = pending?.unitId ?: selected?.id
                    if (unitId != null && !missingName && price != null && !badCost) {
                        val draft = pending ?: CatalogCreation(ar, en, barcode, unitId, price, cost)
                        submit(draft)
                    }
                }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp).testTag("catalog_create_confirm")
            ) {
                Text(when {
                    busy -> lang.tr("جارٍ الحفظ…", "Saving…")
                    pending != null -> lang.tr("أعد الطلب", "Retry request")
                    else -> lang.tr("احفظ الصنف", "Save product")
                })
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(lang.tr("رجوع", "Back")) } }
    )
}

private fun catalogAmount(text: String): BigDecimal? =
    WesternFormatters.enteredDecimal(text)?.takeIf { it.scale() <= 2 && it.precision() - it.scale() <= 14 }
