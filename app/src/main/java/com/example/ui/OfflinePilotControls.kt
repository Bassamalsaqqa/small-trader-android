package com.example.ui

import com.example.ui.components.TraderDialog
import com.example.ui.components.StitchPrimaryButton
import com.example.ui.components.StitchTonalButton
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.data.ProductionTraderRepository
import com.example.data.mobile.contract.v2.OfflineSaleLease
import com.example.data.mobile.offline.PendingCashSale
import com.example.data.mobile.offline.RestrictedOfflineBootstrapStore
import com.example.model.AppLanguage
import com.example.ui.screens.saleDeliveryLabel
import com.example.viewmodel.TraderViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Pilot access and limits come exclusively from the private build and the server. */
@Composable
internal fun OfflinePilotControls(repository: ProductionTraderRepository, viewModel: TraderViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var open by remember(repository) { mutableStateOf(false) }
    var preparing by remember(repository) { mutableStateOf(false) }
    var setupFailed by remember(repository) { mutableStateOf(false) }
    val maxPages = BuildConfig.OFFLINE_CATALOG_MAX_PAGES.toIntOrNull()?.takeIf { it > 0 }
    val maxProducts = BuildConfig.OFFLINE_CATALOG_MAX_PRODUCTS.toIntOrNull()?.takeIf { it > 0 }
    val configured = BuildConfig.OFFLINE_OWNER_PILOT && maxPages != null && maxProducts != null
    val connected = !state.isNetworkOffline
    var firstResume by remember(repository) { mutableStateOf(true) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        viewModel.expireOfflineTenderIfNeeded()
        // The capability effect below already reads the lease on first composition.
        if (configured && !firstResume) viewModel.refreshOfflineLeaseState()
        firstResume = false
    }
    DisposableEffect(repository, configured) {
        viewModel.setOfflineSalesCapabilityEnabled(configured)
        onDispose { repository.isOfflineSalesCapabilityEnabled = false }
    }
    if (state.isScopeInvalidated) return
    val lang = state.language
    val queue = state.offlineQueue
    val connection = if (connected) lang.tr("متصل", "Online") else lang.tr("دون اتصال", "Offline")
    val label = when {
        state.isOfflineSyncing -> lang.tr("جارٍ التحقق والإرسال…", "Checking and sending…")
        preparing -> lang.tr("جارٍ التجهيز…", "Preparing…")
        state.offlineQueueUnavailable -> lang.tr("تعذّر قراءة المبيعات", "Queue unavailable")
        queue == null -> lang.tr("جارٍ التحقق…", "Checking…")
        queue.count == 0 -> lang.tr("البيع دون اتصال", "Offline sales")
        else -> lang.tr("بانتظار التأكيد \u2066${queue.count}\u2069", "Awaiting confirmation ${queue.count}")
    }
    TextButton(
        onClick = { open = true; viewModel.refreshOfflineLeaseState() },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("offline_sales_status")
    ) { Text("$connection · $label", style = MaterialTheme.typography.labelLarge) }
    if (!open) return

    fun dismiss() {
        open = false
        viewModel.clearOfflineSyncMessage()
    }
    val busy = preparing || state.isOfflineSyncing || state.isSubmittingSale
    val lease = state.activeOfflineSaleLease
    TraderDialog(
        onDismissRequest = ::dismiss,
        title = { Text(lang.tr("المبيعات دون اتصال", "Offline sales")) },
        text = {
            LazyColumn(
                modifier = Modifier.heightIn(max = 440.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Text("$connection · $label", style = MaterialTheme.typography.titleMedium)
                    queue?.totals?.forEach { (currency, amount) ->
                        Text(offlineCashAmount(amount, currency, lang),
                            style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    }
                }
                if (state.isPaymentUnverifiedHold) item {
                    Text(lang.tr("تحقّق من البيع السابق قبل المتابعة.", "Check the previous sale before continuing."))
                }
                if (state.offlineSyncFailed || state.offlineQueueUnavailable || setupFailed) item {
                    Text(when {
                        state.offlineQueueUnavailable -> lang.tr(
                            "تعذّر فتح المبيعات المحفوظة. أعد المحاولة بالحساب نفسه.",
                            "Could not read saved sales. Try again with the same account."
                        )
                        setupFailed -> lang.tr(
                            "تعذّر التجهيز. تحقّق من الاتصال والصلاحيات.", "Could not prepare. Check your connection and access."
                        )
                        else -> lang.tr("لم يكتمل الإرسال. راجع حالة كل عملية.", "Sending stopped. Check each sale below.")
                    }, color = MaterialTheme.colorScheme.error)
                }
                if (queue?.canSync == true && !state.isPaymentUnverifiedHold) item {
                    if (connected) {
                        StitchPrimaryButton(
                            onClick = viewModel::syncOfflineSales,
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("offline_sync")
                        ) { Text(lang.tr("تحقّق وأرسل المعلّق", "Check and send pending sales")) }
                    } else {
                        Text(lang.tr("اتّصل بالإنترنت ثم أرسل المبيعات المحفوظة.", "Reconnect, then send your saved sales."))
                    }
                }
                if (state.offlineConfirmedCount > 0 && queue != null && !busy) item {
                    Text(lang.tr(
                        "تأكّد تسجيل \u2066${state.offlineConfirmedCount}\u2069 من المبيعات. راجع الفواتير في المبيعات.",
                        "Sales confirmed: ${state.offlineConfirmedCount}. Review the invoices in Sales."
                    ), modifier = Modifier.testTag("offline_confirmed"))
                }
                items(queue?.sales.orEmpty()) { sale -> PendingSaleRow(sale, lang) }
                if (!configured) item {
                    Text(lang.tr("تجهيز الأصناف غير متاح.", "Catalog preparation is unavailable."))
                }
                if (lease != null) item { LeaseExpiry(lease, lang) }
                if (configured && queue?.count == 0 && !state.isPaymentUnverifiedHold) item {
                    StitchTonalButton(
                        enabled = connected && !busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("offline_prepare"),
                        onClick = {
                            if (preparing) return@StitchTonalButton
                            viewModel.clearOfflineSyncMessage()
                            preparing = true
                            setupFailed = false
                            scope.launch {
                                viewModel.setPreparingOfflineLease(true)
                                try {
                                    repository.prepareOfflineCatalog(requireNotNull(maxPages), requireNotNull(maxProducts)) {}.getOrThrow()
                                    val acquired = repository.acquireOfflineSaleLease().getOrThrow()
                                    withContext(Dispatchers.IO) {
                                        RestrictedOfflineBootstrapStore(context).save(repository, acquired, repository.offlineLeaseStore)
                                    }
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    setupFailed = true
                                } finally {
                                    preparing = false
                                    viewModel.setPreparingOfflineLease(false)
                                }
                            }
                        }
                    ) {
                        Text(if (lease == null) lang.tr("جهّز البيع دون اتصال", "Prepare offline sales")
                            else lang.tr("تحديث الأصناف والإذن", "Refresh items and access"))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = ::dismiss) { Text(lang.tr("إغلاق", "Close")) } }
    )
}

@Composable
internal fun PendingSaleRow(sale: PendingCashSale, lang: AppLanguage) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        HorizontalDivider()
        Text(saleDeliveryLabel(lang, sale.status.wireValue, local = true).orEmpty(), fontWeight = FontWeight.Bold)
        Text(offlineCashAmount(sale.settled, sale.currency, lang))
        Text("\u2066${sale.reference}\u2069", style = MaterialTheme.typography.bodyMedium)
        if (sale.status == com.example.data.mobile.outbox.OutboxStatus.CONFLICT ||
            sale.status == com.example.data.mobile.outbox.OutboxStatus.AUTH_BLOCKED) {
            Text(lang.tr(
                "لا تكرّر البيع. أعطِ المسؤول هذا المرجع لمراجعة البيع والنقد قبل تجديد الإذن.",
                "Do not repeat the sale. Ask the manager to check this reference and the cash before renewing access."
            ))
        }
    }
}

@Composable
internal fun LeaseExpiry(lease: OfflineSaleLease, lang: AppLanguage) {
    val expiry = remember(lease.expiresAt) {
        OfflineSaleLease.parseRfc3339Millis(lease.expiresAt)?.let {
            SimpleDateFormat("yyyy-MM-dd HH:mm z", Locale.US).format(Date(it))
        } ?: lease.expiresAt
    }
    Text(lang.tr("انتهاء إذن البيع \u2066$expiry\u2069", "Offline access expires $expiry"))
}

/** Use the capabilities delivered with the callback. A synchronous query inside
 * onLost can still describe the previous network during an airplane-mode change. */
@Composable
internal fun ObserveTraderConnectivity(viewModel: TraderViewModel) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    DisposableEffect(context, viewModel) {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        if (manager == null) {
            viewModel.setNetworkOffline(true)
            return@DisposableEffect onDispose { }
        }
        var disposed = false
        var validated = false
        var active: Network? = null
        fun update(online: Boolean) {
            if (validated && !online && viewModel.uiState.value.isOfflineSalesCapabilityEnabled) {
                viewModel.refreshOfflineLeaseState()
            }
            validated = online
            viewModel.setNetworkOffline(!online)
        }
        fun NetworkCapabilities.isOnline() = hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                scope.launch(Dispatchers.Main.immediate) {
                    if (!disposed && active != network) {
                        active = network
                        update(false)
                    }
                }
            }
            override fun onLost(network: Network) {
                scope.launch(Dispatchers.Main.immediate) {
                    if (!disposed && active == network) {
                        active = null
                        update(false)
                    }
                }
            }
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                scope.launch(Dispatchers.Main.immediate) {
                    if (!disposed && active == network) update(capabilities.isOnline())
                }
            }
        }
        manager.registerDefaultNetworkCallback(callback)
        active = manager.activeNetwork
        update(active?.let { manager.getNetworkCapabilities(it) }?.isOnline() == true)
        onDispose {
            disposed = true
            manager.unregisterNetworkCallback(callback)
        }
    }
}
