package com.example.viewmodel

import com.example.data.ProductionTraderRepository.ReceiptDraft
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

internal data class ReceiptState(
    val bill: String,
    val line: String,
    val operation: String = UUID.randomUUID().toString(),
    val pending: ReceiptDraft? = null,
    val loading: Boolean = true,
    val busy: Boolean = false,
    val blocked: Boolean = false,
    val failed: Boolean = false,
    val confirmed: Boolean = false
)

// Owned by TraderViewModel. A recreated dialog observes the same attempt and result.
internal class ReceiptSession(
    private val scope: CoroutineScope,
    private val lookup: suspend (String, String) -> ReceiptDraft?
) {
    private val current = MutableStateFlow<ReceiptState?>(null)
    val state = current.asStateFlow()

    fun open(bill: String, line: String) {
        val old = current.value
        if (old?.busy == true || (old?.bill == bill && old.line == line && !old.blocked)) return
        load(ReceiptState(bill, line))
    }

    private fun load(request: ReceiptState) {
        current.value = request
        scope.launch {
            val result = try {
                val draft = lookup(request.bill, request.line)
                request.copy(loading = false, pending = draft, operation = draft?.operation ?: request.operation)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                request.copy(loading = false, blocked = true)
            }
            current.compareAndSet(request, result)
        }
    }

    fun submit(ready: ReceiptState, send: ((Boolean) -> Unit) -> Unit) {
        if (ready.loading || ready.busy || ready.blocked || ready.confirmed) return
        val sending = ready.copy(busy = true, failed = false)
        if (!current.compareAndSet(ready, sending)) return
        send { success ->
            if (current.value == sending) {
                if (success) current.value = sending.copy(busy = false, confirmed = true)
                else load(ReceiptState(ready.bill, ready.line, failed = true))
            }
        }
    }

    fun dismiss(shown: ReceiptState?) {
        if (shown?.busy != true) current.compareAndSet(shown, null)
    }
}
