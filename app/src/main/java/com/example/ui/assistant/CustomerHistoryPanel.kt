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
internal fun CustomerHistoryPanel(lang: AppLanguage, enabled: Boolean, reviewing: Boolean,
    onEditing: (Boolean) -> Unit = {}, act: (HistoryAction) -> Unit) = with(lang) {
    var text by remember { mutableStateOf("") }
    val action = historyAction(text)
    val wide = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    TraderField(text, { if (it.length <= 256) { text = it; onEditing(it.isNotBlank()) } }, Modifier.fillMaxWidth(),
        enabled = enabled, label = { Text(tr("متابعة أو تصحيح", "Follow up or correct")) })
    if (text.isNotBlank() && action == null) {
        Text(tr("اختر عرض الكشف أو غيّر الزبون برمزه.", "Choose to view the statement or change customer by code."))
    }
    if (action != HistoryAction.CORRECT) {
        OutlinedButton({ act(if (reviewing) HistoryAction.READ_ONLY else HistoryAction.STATEMENT) }, wide,
            enabled = enabled && (text.isBlank() || action != null)) {
            Text(if (reviewing) tr("إلغاء المشاركة وعرض الكشف فقط", "Cancel sharing and just view the statement")
                else tr("عرض كشف الشهر الماضي فقط", "View last month’s statement only"))
        }
    }
    if (text.isBlank() || action == HistoryAction.CORRECT) {
        OutlinedButton({ act(HistoryAction.CORRECT) }, wide, enabled = enabled) {
            Text(if (reviewing) tr("إلغاء المشاركة وتغيير الزبون", "Cancel sharing and change customer")
                else tr("تغيير الزبون بالرمز", "Change customer by code"))
        }
    }
}
