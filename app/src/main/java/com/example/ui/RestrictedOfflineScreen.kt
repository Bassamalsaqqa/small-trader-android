package com.example.ui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.example.ui.components.TraderDialog
import com.example.ui.components.StitchPrimaryButton
import com.example.ui.components.StitchTonalButton
import com.example.ui.components.TraderField
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.ProductionTraderRepository.TenderLease
import com.example.data.ProductSearch
import com.example.data.SaleBlock
import com.example.data.mobile.contract.ClientUuid
import com.example.data.mobile.contract.v2.PaymentDecimalConsistency
import com.example.data.mobile.offline.OfflineQueueSummary
import com.example.data.mobile.offline.RestrictedOfflineWorkspace
import com.example.model.AppLanguage
import com.example.model.BasketItem
import com.example.model.InvoiceRecord
import com.example.model.WesternFormatters
import com.example.ui.components.SelectAllNumericField
import com.example.ui.components.StitchBidiUtils
import java.math.BigDecimal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal fun offlineSettlementFits(amount: BigDecimal, precision: Int): Boolean =
    PaymentDecimalConsistency.fitsSaleTotal(amount, precision)

/** Keep change smaller than a cent visible while the cash entry remains independent. */
internal fun offlineCashAmount(amount: BigDecimal, currency: String, lang: AppLanguage): String =
    StitchBidiUtils.reviewMoney(amount, currency, lang)

private val quantityPattern = Regex("[0-9]{1,14}(\\.[0-9]{1,6})?")
private val cashPattern = Regex("[0-9]{1,14}(\\.[0-9]{1,2})?")

/** Never interpret a misplaced thousands separator as a different cash amount. */
internal fun offlineDecimal(input: String, cash: Boolean): BigDecimal? {
    if (input.any { it !in '0'..'9' && it !in '٠'..'٩' && it !in '۰'..'۹' && it != '.' && it != '٫' }) return null
    val digits = WesternFormatters.sanitizeWesternDigits(input)
    return digits.takeIf { it.matches(if (cash) cashPattern else quantityPattern) }
        ?.toBigDecimalOrNull()?.takeIf { it.signum() > 0 }
}

@Composable
internal fun RestrictedOfflineScreen(
    baseOrigin: String,
    lang: AppLanguage,
    onRetry: () -> Unit,
    onLogout: () -> Unit
) {
    val context = LocalContext.current.applicationContext
    var loading by remember { mutableStateOf(true) }
    val workspace by produceState<RestrictedOfflineWorkspace?>(null, context, baseOrigin) {
        val loaded = RestrictedOfflineWorkspace.open(context, baseOrigin)
        value = loaded
        if (loaded == null) loading = false
        awaitDispose { loaded?.close() }
    }
    val active = workspace
    var hold by remember(active) { mutableStateOf(true) }
    var queue by remember(active) { mutableStateOf<OfflineQueueSummary?>(null) }
    var busy by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf<(() -> Unit)?>(null) }
    var hasBasket by remember { mutableStateOf(false) }
    LaunchedEffect(active) {
        if (active == null) return@LaunchedEffect
        while (true) {
            try {
                hold = active.needsPaymentCheck()
                queue = active.pending()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // An expired, locked or changed scope must release the entire workspace UI.
                queue = null
                hold = true
                loading = false
                break
            }
            loading = false
            delay(1000)
        }
    }
    val saved = queue
    val editing = active != null && saved != null && !hold
    fun leave(action: () -> Unit) {
        if (busy) return
        if (editing && hasBasket) leaving = action else action()
    }
    leaving?.let { action ->
        TraderDialog(
            onDismissRequest = { leaving = null },
            title = { Text(lang.tr("مغادرة البيع؟", "Leave this sale?")) },
            text = { Text(modifier = Modifier.verticalScroll(rememberScrollState()), text = lang.tr("ستفقد السلة الحالية فقط.", "Only this unsaved basket will be lost.")) },
            confirmButton = { TextButton(onClick = { leaving = null; action() }) { Text(lang.tr("مغادرة", "Leave")) } },
            dismissButton = { TextButton(onClick = { leaving = null }) { Text(lang.tr("متابعة البيع", "Keep editing")) } }
        )
    }
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding().padding(horizontal = 16.dp)) {
        if (loading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            return@Column
        }
        if (active == null || saved == null || hold) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(vertical = 16.dp)) {
                item {
                    Text(lang.tr("المبيعات دون اتصال", "Offline sales"), style = MaterialTheme.typography.headlineSmall)
                }
                item {
                    Text(if (saved == null) lang.tr(
                        "إذن البيع غير متاح أو انتهت صلاحيته. المبيعات المحفوظة باقية على الجهاز.",
                        "Offline access is unavailable or expired. Saved sales remain on this device."
                    ) else lang.tr(
                        "هناك بيع لم يصل تأكيده. لا تكرّر البيع أو تقبض مرة أخرى. اتّصل وتحقّق بالحساب نفسه.",
                        "A previous sale needs confirmation. Do not charge again. Reconnect and check with the same account."
                    ), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag("offline_hold_notice"))
                }
                item {
                    StitchPrimaryButton(onClick = { leave(onRetry) }, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(lang.tr("الاتصال والتحقّق", "Reconnect and check"))
                    }
                }
                if (saved != null && saved.count > 0) {
                    item { Text(lang.tr("على الجهاز بانتظار التأكيد \u2066${saved.count}\u2069", "Saved here, awaiting confirmation ${saved.count}")) }
                    items(saved.sales) { PendingSaleRow(it, lang) }
                }
                item { TextButton(onClick = { leave(onLogout) }, enabled = !busy) { Text(lang.tr("تسجيل الخروج", "Sign out")) } }
            }
        } else {
            RestrictedCashSale(active, lang, saved, busy, { busy = it }, { hasBasket = it },
                onRetry = { leave(onRetry) }, onLogout = { leave(onLogout) })
        }
    }
}

@Composable
private fun RestrictedCashSale(
    active: RestrictedOfflineWorkspace, lang: AppLanguage, queue: OfflineQueueSummary, busy: Boolean,
    onBusy: (Boolean) -> Unit, onBasketChange: (Boolean) -> Unit, onRetry: () -> Unit, onLogout: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val products by active.products.collectAsState()
    val lease = active.lease
    var basket by remember(active) { mutableStateOf<List<BasketItem>>(emptyList()) }
    var tender by remember(active) { mutableStateOf("") }
    var search by remember(active) { mutableStateOf("") }
    var eventId by remember(active) { mutableStateOf(ClientUuid.random().value) }
    val quantities = remember(active) { mutableStateMapOf<String, String>() }
    var review by remember(active) { mutableStateOf(false) }
    var savedRef by remember(active) { mutableStateOf<String?>(null) }
    var failed by remember(active) { mutableStateOf(false) }
    var showQueue by remember(active) { mutableStateOf(false) }
    // One read per review, resume or changed queue. Never key this on amount, tender or search.
    var resumed by remember(active) { mutableStateOf(false) }
    var revision by remember(active) { mutableIntStateOf(0) }
    androidx.lifecycle.compose.LifecycleResumeEffect(active) {
        resumed = true
        onPauseOrDispose {
            resumed = false
            revision++ // A pause and resume can both precede the next frame.
        }
    }
    val checking = review && resumed && !busy
    val requested = revision
    var access by remember(active, queue, checking, requested) { mutableStateOf<TenderLease?>(null) }
    var loadingLimits by remember(active, queue, checking, requested) { mutableStateOf(checking) }
    LaunchedEffect(active, queue, checking, requested) {
        if (!checking) return@LaunchedEffect
        val result = try {
            active.tenderLease()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        access = result
        loadingLimits = false
        if (result != null) {
            delay(result.deadlineElapsed - android.os.SystemClock.elapsedRealtime())
            access = null
        }
    }
    val visible = remember(products, search) {
        if (search.isBlank()) products else ProductSearch.search(products, search)
    }
    val valid = basket.isNotEmpty() && basket.all { line ->
        offlineDecimal(quantities[line.lineId].orEmpty(), cash = false)?.compareTo(line.quantity) == 0
    }
    val amounts = remember(basket, valid, lease) {
        if (!valid) null else runCatching { basket.map { it.calculateLine(lease.currencyMinorUnits) } }.getOrNull()
    }
    val total = amounts?.fold(BigDecimal.ZERO) { sum, line -> sum.add(line.lineTotal.value) }
    val cash = offlineDecimal(tender, cash = true)?.takeIf { PaymentDecimalConsistency.fitsCashEntry(it, lease.currencyMinorUnits) }
    val payable = total != null && offlineSettlementFits(total, lease.currencyMinorUnits)
    fun paymentBlock(): SaleBlock? {
        if (!resumed || requested != revision || loadingLimits) return SaleBlock.OFFLINE_CHECKING
        val current = access ?: return SaleBlock.OFFLINE_LEASE
        return current.blockFor(total ?: return SaleBlock.TOTAL, basket)
    }
    val block = if (review && payable && !busy) paymentBlock() else null
    fun money(value: BigDecimal) = offlineCashAmount(value, lease.currency, lang)

    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
        item {
            Text(lang.tr("بيع نقدي دون اتصال", "Offline cash sale"), style = MaterialTheme.typography.headlineSmall)
            Text(lang.tr("وفق الإذن المحفوظ فقط. لم نتحقّق من الصلاحيات الحالية.",
                "Using saved access only. Current permissions have not been verified."))
            LeaseExpiry(lease, lang)
            TextButton(onClick = onRetry, enabled = !busy) { Text(lang.tr("الاتصال والتحقّق", "Reconnect and check")) }
        }
        if (queue.count > 0) item {
            StitchTonalButton(onClick = { showQueue = !showQueue }, modifier = Modifier.fillMaxWidth()) {
                Text(lang.tr("المبيعات بانتظار التأكيد \u2066${queue.count}\u2069", "Sales awaiting confirmation ${queue.count}"))
            }
        }
        if (showQueue) items(queue.sales) { PendingSaleRow(it, lang) }
        if (savedRef != null) item {
            Text(lang.tr("إيصال مؤقت، محفوظ على الجهاز بانتظار الإرسال", "Provisional receipt saved here, waiting to send"))
            Text("\u2066$savedRef\u2069")
        }
        if (basket.isNotEmpty()) item {
            Text(lang.tr("السلة", "Basket"), style = MaterialTheme.typography.titleLarge)
            if (total != null) Text(money(total), style = MaterialTheme.typography.headlineMedium)
            StitchPrimaryButton(onClick = { review = !review }, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(if (review) lang.tr("إضافة صنف", "Add items") else lang.tr("مراجعة السلة", "Review basket"))
            }
        }
        if (!review) {
            item {
                TraderField(value = search, onValueChange = { search = it }, singleLine = true,
                    label = { Text(lang.tr("الاسم أو الكود أو الباركود", "Name, SKU or barcode")) },
                    modifier = Modifier.fillMaxWidth())
            }
            if (visible.isEmpty()) item { Text(lang.tr("لا توجد أصناف مطابقة", "No matching items")) }
            items(visible, key = { it.id }) { product ->
                StitchTonalButton(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    enabled = !busy && product.priceExact != null,
                    onClick = {
                        val existing = basket.find { it.product.id == product.id }
                        val line = existing?.copy(quantity = existing.quantity.add(BigDecimal.ONE)) ?: BasketItem(
                            product = product, quantity = BigDecimal.ONE, unitPriceExact = requireNotNull(product.priceExact),
                            taxRateId = lease.taxRateId?.value, taxRateExact = lease.taxRate?.value ?: BigDecimal.ZERO,
                            isTaxInclusive = lease.taxCalculation == "inclusive"
                        )
                        quantities[line.lineId] = line.quantity.toPlainString()
                        basket = if (existing == null) basket + line else basket.map { if (it.lineId == line.lineId) line else it }
                        savedRef = null
                        onBasketChange(true)
                    }
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        Text(product.name(lang), fontWeight = FontWeight.Bold)
                        Text(listOfNotNull(product.sku, product.unit(lang), product.priceExact?.let { money(it) }
                            ?: lang.tr("السعر غير متاح", "Price unavailable")).joinToString(" · "))
                    }
                }
            }
        } else {
            items(basket, key = { it.lineId }) { line ->
                val value = quantities[line.lineId].orEmpty()
                Text(line.product.name(lang) + " · " + money(line.unitPriceExact))
                SelectAllNumericField(
                    value = value, enabled = !busy, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    onValueChange = { text ->
                        if (text.length <= 32) {
                            quantities[line.lineId] = text
                            offlineDecimal(text, cash = false)?.let { quantity ->
                                basket = basket.map { if (it.lineId == line.lineId) it.copy(quantity = quantity) else it }
                            }
                        }
                    },
                    isError = offlineDecimal(value, cash = false) == null,
                    errorDescription = lang.tr("أدخل كمية موجبة حتى ٦ منازل عشرية.", "Enter a positive quantity with up to six decimal places."),
                    label = { Text(lang.tr("الكمية", "Quantity")) }
                )
                TextButton(enabled = !busy, onClick = {
                    quantities.remove(line.lineId)
                    basket = basket.filterNot { it.lineId == line.lineId }
                    if (basket.isEmpty()) {
                        tender = ""
                        review = false
                        onBasketChange(false)
                    }
                }) { Text(lang.tr("حذف الصنف", "Remove item")) }
            }
            if (payable && block == null && !busy) item {
                SelectAllNumericField(
                    value = tender, enabled = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    onValueChange = { if (it.length <= 32 && paymentBlock() == null) tender = it },
                    isError = tender.isNotEmpty() && cash == null,
                    errorDescription = lang.tr("أدخل مبلغاً موجباً حتى منزلتين عشريتين.", "Enter a positive amount with up to two decimal places."),
                    label = { Text(lang.tr("كم استلمت؟", "Cash received")) }
                )
            }
            item {
                when {
                    !payable -> Text(lang.tr("راجع الكمية والإجمالي قبل القبض.", "Check quantities and total before collecting cash."))
                    block != null -> Text(lang.tr(block.ar, block.en), modifier = Modifier.testTag("offline_tender_block"))
                    !busy && cash != null -> {
                        val remaining = total.subtract(cash)
                        val label = if (remaining.signum() > 0) lang.tr("ناقص", "Short") else lang.tr("أرجع للزبون", "Give back")
                        Text(label + " " + money(remaining.abs()), style = MaterialTheme.typography.titleLarge)
                    }
                }
                if (failed) Text(lang.tr("تعذّر تأكيد الحفظ. راجع المبيعات المحفوظة قبل المتابعة.",
                    "Could not verify the save. Review saved sales before continuing."), color = MaterialTheme.colorScheme.error)
                StitchPrimaryButton(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    enabled = !busy && payable && block == null && cash != null && cash >= total,
                    onClick = {
                        if (busy || total == null || cash == null || paymentBlock() != null) return@StitchPrimaryButton
                        access = null
                        val invoice = InvoiceRecord(
                            id = eventId, clientEventId = eventId, invoiceNumber = 0, timestamp = lease.issuedAt,
                            items = basket, subtotalExact = total, discountExact = BigDecimal.ZERO, netTotalExact = total,
                            cashReceivedExact = cash, changeReturnedExact = cash.subtract(total),
                            customerNote = "", cashierNameAr = "", cashierNameEn = "", currency = lease.currency,
                            currencyMinorUnits = lease.currencyMinorUnits,
                            taxExact = amounts.fold(BigDecimal.ZERO) { sum, line -> sum.add(line.taxAmount.value) }
                        )
                        onBusy(true)
                        scope.launch {
                            try {
                                val saved = active.capture(invoice).getOrThrow()
                                savedRef = saved.localReceiptNumber
                                eventId = ClientUuid.random().value
                                quantities.clear()
                                basket = emptyList()
                                tender = ""
                                search = ""
                                review = false
                                failed = false
                                onBasketChange(false)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                failed = true
                            } finally {
                                // Even an uncertain save may have consumed the last slot.
                                revision++
                                onBusy(false)
                            }
                        }
                    }
                ) { Text(lang.tr("حفظ بيع نقدي مؤقت", "Save provisional sale")) }
            }
        }
        item { TextButton(onClick = onLogout, enabled = !busy) { Text(lang.tr("تسجيل الخروج", "Sign out")) } }
    }
}
