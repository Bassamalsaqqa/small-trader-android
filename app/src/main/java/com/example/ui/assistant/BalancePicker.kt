package com.example.ui.assistant

import android.os.SystemClock
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.data.mobile.assistant.BalanceList
import com.example.model.AppLanguage
import kotlinx.coroutines.delay

@Composable
internal fun BalancePicker(lang: AppLanguage, list: BalanceList, enabled: Boolean, run: RunTask, onCancel: () -> Unit) = with(lang) {
    val focus = remember(list) { FocusRequester() }
    LaunchedEffect(list, enabled) {
        if (enabled) {
            focus.requestFocus()
            delay((list.deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0))
            run { discardBalanceList() }
        }
    }
    Text(if (list.role == "customer") tr("أي زبون تقصد؟", "Which customer do you mean?")
        else tr("أي مورّد تقصد؟", "Which supplier do you mean?"),
        Modifier.semantics { heading() }.focusRequester(focus).focusable(), style = MaterialTheme.typography.titleLarge)
    for (option in list.options) {
        OutlinedButton(onClick = { run { chooseBalance(list, option) } }, enabled = enabled,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text("\u2068" + option.label + "\u2069" + option.code?.let { " · " + isolate(it) }.orEmpty())
        }
    }
    TextButton(onClick = { onCancel(); run { discardBalanceList() } }, enabled = enabled) { Text(tr("إلغاء", "Cancel")) }
}
