package com.example.ui

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.example.BuildConfig
import com.example.data.ProductionTraderRepository
import com.example.viewmodel.TraderViewModel
import kotlinx.coroutines.launch

/** Owner opt-in composition. No business limits or lease authority originate here. */
@Composable
internal fun OfflinePilotControls(repository: ProductionTraderRepository, viewModel: TraderViewModel) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var busy by remember(repository) { mutableStateOf(false) }
    var status by remember(repository) { mutableStateOf("") }
    val maxPages = BuildConfig.OFFLINE_CATALOG_MAX_PAGES.toIntOrNull()?.takeIf { it > 0 }
    val maxProducts = BuildConfig.OFFLINE_CATALOG_MAX_PRODUCTS.toIntOrNull()?.takeIf { it > 0 }
    val configured = BuildConfig.OFFLINE_OWNER_PILOT && maxPages != null && maxProducts != null
    val offline = !hasValidatedConnection(viewModel)
    DisposableEffect(repository, configured) {
        viewModel.setOfflineSalesCapabilityEnabled(configured)
        onDispose {
            repository.isOfflineSalesCapabilityEnabled = false
        }
    }
    Column {
        Text("Offline pilot / تجربة البيع دون اتصال")
        Text(if (offline) "Offline / دون اتصال" else "Online / متصل")
        Text("Pending synchronization / غير مرحّلة بعد: ${state.pendingOfflineSalesCount}")
        if (!configured) Text("Configure catalog preparation bounds / اضبط حدود تجهيز الكتالوج")
        Button(enabled = configured && !busy && !offline, onClick = {
            busy = true
            scope.launch {
                try {
                    val prepared = repository.prepareOfflineCatalog(requireNotNull(maxPages), requireNotNull(maxProducts)) {
                        scope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) {
                            status = "Prepared / تم تجهيز: $it"
                        }
                    }
                    val acquired = prepared.fold(
                        onSuccess = { repository.acquireOfflineSaleLease().mapCatching { lease ->
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                com.example.data.mobile.offline.RestrictedOfflineBootstrapStore(context)
                                    .save(repository, lease, repository.offlineLeaseStore)
                            }
                        } },
                        onFailure = { Result.failure(it) }
                    )
                    status = if (acquired.isSuccess) "Lease ready / الإذن جاهز" else
                        "Preparation failed / فشل التجهيز: ${acquired.exceptionOrNull()?.message.orEmpty()}"
                    viewModel.refreshOfflineLeaseState()
                } finally { busy = false }
            }
        }) { Text(if (busy) "Preparing / جار التجهيز" else "Prepare offline sales / تجهيز البيع دون اتصال") }
        if (status.isNotEmpty()) Text(status)
        Button(enabled = !busy && !offline, onClick = { viewModel.syncOfflineSales() }) {
            Text("Synchronize pending sales / مزامنة المبيعات المعلقة")
        }
    }
}

/** Connectivity is also needed by online checkout when offline capture is disabled. */
@Composable
internal fun hasValidatedConnection(pilot: TraderViewModel? = null): Boolean {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var validated by remember(context) { mutableStateOf(false) }
    DisposableEffect(context, pilot) {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return@DisposableEffect onDispose { }
        var disposed = false
        fun update() {
            val online = manager.getNetworkCapabilities(manager.activeNetwork)
                ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
            scope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) {
                if (disposed) return@launch
                validated = online
                pilot?.setNetworkOffline(!online)
            }
        }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = update()
            override fun onLost(network: Network) = update()
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = update()
        }
        manager.registerDefaultNetworkCallback(callback)
        update()
        onDispose {
            disposed = true
            manager.unregisterNetworkCallback(callback)
        }
    }
    return validated
}
