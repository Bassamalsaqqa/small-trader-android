package com.example.ui.screens

import com.example.ui.components.StitchPrimaryButton
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.ProductionTraderRepository.BillNoLongerPosted
import com.example.model.AppLanguage
import com.example.model.PurchaseBill
import com.example.viewmodel.TraderUiState
import kotlinx.coroutines.CancellationException

internal fun AppLanguage.billStatus(status: String) = when (status) {
    "draft" -> tr("مسودة", "Draft")
    "void" -> tr("ملغاة", "Void")
    else -> tr("غير مرحّلة", "Not posted")
}

internal val LocalBillReader = staticCompositionLocalOf<(suspend (PurchaseBill) -> PurchaseBill)?> { null }

@Composable
internal fun BillDialog(
    summary: PurchaseBill,
    state: TraderUiState,
    close: () -> Unit,
    content: @Composable (PurchaseBill) -> Unit
) {
    if (state.isScopeInvalidated || !state.currentSession.canReadBills()) return
    val read = LocalBillReader.current
    val lang = state.language
    // Each authenticated repository, selection and refresh owns a separate result slot.
    key(read, state.currentSession, state.activeWarehouseScope, summary) {
        Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            if (!summary.isPosted) {
                StatusNotice(lang, summary.status, close)
                return@Dialog
            }
            if (state.currentSession.isDemoSession) {
                content(summary)
                return@Dialog
            }
            var retry by remember { mutableIntStateOf(0) }
            key(retry) {
                var result by remember { mutableStateOf<Result<PurchaseBill>?>(null) }
                LaunchedEffect(Unit) {
                    result = try {
                        Result.success(checkNotNull(read).invoke(summary))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        Result.failure(error)
                    }
                }
                val detail = result?.getOrNull()
                val changed = result?.exceptionOrNull() as? BillNoLongerPosted
                if (changed != null) {
                    StatusNotice(lang, changed.status, close)
                } else if (detail != null) {
                    content(detail)
                } else {
                    Surface(shape = MaterialTheme.shapes.large) {
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (result == null) {
                                CircularProgressIndicator()
                                Text(lang.tr("جارٍ تحميل تفاصيل الفاتورة…", "Loading bill details…"))
                            } else {
                                Text(lang.tr("تعذر تحميل تفاصيل الفاتورة.", "Could not load bill details."))
                                StitchPrimaryButton(onClick = { retry++ }) {
                                    Text(lang.tr("إعادة المحاولة", "Retry"))
                                }
                            }
                            TextButton(onClick = close) { Text(lang.tr("إغلاق", "Close")) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusNotice(lang: AppLanguage, status: String, close: () -> Unit) {
    Surface(Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = 16.dp), shape = MaterialTheme.shapes.large) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(lang.tr("فاتورة شراء", "Purchase bill"), style = MaterialTheme.typography.titleMedium)
            Text(lang.billStatus(status))
            TextButton(onClick = close) { Text(lang.tr("إغلاق", "Close")) }
        }
    }
}
