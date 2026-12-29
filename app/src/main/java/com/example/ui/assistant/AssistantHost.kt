package com.example.ui.assistant

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.example.BuildConfig
import com.example.data.mobile.assistant.*
import com.example.data.mobile.readclient.http.OkHttpTransport
import com.example.data.mobile.session.StaffAuthState
import com.example.model.AppLanguage
import com.example.ui.staff.StaffWorkspaceViewModel
import kotlinx.coroutines.*

internal val LocalAssistant = staticCompositionLocalOf<((AppLanguage) -> Unit)?> { null }

@Composable
internal fun AssistantButton(lang: AppLanguage) {
    val open = LocalAssistant.current ?: return
    IconButton(onClick = { open(lang) }, modifier = Modifier.size(48.dp)) {
        Icon(Icons.Default.Chat, lang.tr("مساعد التاجر", "Merchant assistant"))
    }
}

@Composable
internal fun AssistantHost(model: StaffWorkspaceViewModel, merchant: Boolean, content: @Composable () -> Unit) {
    if (!BuildConfig.ASSISTANT_V2) return content()
    val coordinator = model.getCoordinator() ?: return content()
    val ready = coordinator.authState as? StaffAuthState.ReadReady ?: return content()
    val transport = coordinator.transport as? OkHttpTransport ?: return content()
    val generation = coordinator.currentGeneration
    val company = ready.bootstrap.companyId
    val session = ready.session
    val directory = LocalContext.current.noBackupFilesDir
    key(coordinator, generation, ready) {
        val scope = rememberCoroutineScope()
        fun active() = scope.isActive && model.getCoordinator() === coordinator &&
            coordinator.isScopeActive(generation, company) && coordinator.authState === ready
        val machine = remember {
            val client = AssistantClient(transport, transport.validatedOrigin, company.value, session.actorUlid.value,
                token = {
                    if (!active() || session.expiresAtEpochMs <= System.currentTimeMillis()) throw AssistantFailure("DENIED")
                    session.token
                }, denied = {
                    coordinator.denyMerchantRequest(generation, ready)
                    model.merchantRequestDenied(coordinator, generation, company.value)
                })
            val recovery = AssistantRecovery(directory, transport.validatedOrigin, session.deviceUuid.value,
                session.actorUlid.value, company.value)
            AssistantSession(client, recovery, ready.bootstrap.baseCurrency,
                merchant && ready.bootstrap.currencyMinorUnits == 2)
        }
        var state by remember { mutableStateOf(Workspace()) }
        var language by remember { mutableStateOf<AppLanguage?>(null) }
        fun run(task: AssistantSession.() -> Unit) {
            if (state.busy || !active()) return
            state = state.copy(busy = true, error = null)
            scope.launch {
                val error = withContext(Dispatchers.IO) {
                    try {
                        machine.task()
                        null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: AssistantFailure) {
                        if (e.code == "DENIED") machine.clear()
                        e.code
                    } catch (_: Exception) {
                        "UNAVAILABLE"
                    }
                }
                if (active()) {
                    state = Workspace(machine.actions, machine.card, machine.pending != null, machine.stale, false, error)
                } else {
                    language = null
                    state = Workspace()
                }
            }
        }
        LaunchedEffect(machine) { run { open() } }
        val launcher: ((AppLanguage) -> Unit)? = if (state.pending || state.actions.isNotEmpty()) {
            { lang -> if (active()) language = lang }
        } else null
        CompositionLocalProvider(LocalAssistant provides launcher, content = content)
        language?.let { lang ->
            Dialog(onDismissRequest = { language = null },
                properties = DialogProperties(usePlatformDefaultWidth = false, securePolicy = SecureFlagPolicy.SecureOn)) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AssistantScreen(lang, ready.bootstrap.companyName, ready.bootstrap.staff.name, state, ::run) {
                        language = null
                    }
                }
            }
        }
    }
}

internal data class Workspace(
    val actions: List<String> = emptyList(), val card: Json? = null,
    val pending: Boolean = false, val stale: Boolean = false,
    val busy: Boolean = false, val error: String? = null
)
