package com.example.viewmodel

import com.example.data.ProductionTraderRepository.ReceiptDraft
import com.example.data.ProductionTraderRepository.ReceiptHistory
import com.example.model.Product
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
    val completed: Map<String, ReceiptDraft> = emptyMap(),
    val reviewedReceipts: Set<String> = emptySet(),
    val loading: Boolean = true,
    val busy: Boolean = false,
    val blocked: Boolean = false,
    val failed: Boolean = false,
    val confirmed: Boolean = false
)

// Owned by TraderViewModel. A recreated dialog observes the same attempt and result.
internal class ReceiptSession(
    private val scope: CoroutineScope,
    private val readProduct: suspend (String) -> Product? = { null },
    private val lookup: suspend (String, String) -> ReceiptHistory
) {
    private val current = MutableStateFlow<ReceiptState?>(null)
    val state = current.asStateFlow()

    suspend fun resolveProduct(id: String): Product? = try {
        readProduct(id)?.takeIf { it.id == id && it.isStockTracked }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    fun open(bill: String, line: String) {
        val old = current.value
        if (old?.busy == true || (old?.bill == bill && old.line == line && !old.blocked)) return
        load(ReceiptState(bill, line))
    }

    private fun load(request: ReceiptState) {
        current.value = request
        scope.launch {
            val result = try {
                val history = lookup(request.bill, request.line)
                val draft = history.pending
                request.copy(loading = false, pending = draft, completed = history.completed,
                    operation = draft?.operation ?: request.operation)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                request.copy(loading = false, blocked = true)
            }
            current.compareAndSet(request, result)
        }
    }

    fun acknowledge(shown: ReceiptState) {
        if (shown.completed.isEmpty() || shown.busy || shown.loading || shown.blocked) return
        current.compareAndSet(shown, shown.copy(
            completed = emptyMap(), reviewedReceipts = shown.completed.values.map { it.operation }.toSet(),
            failed = false
        ))
    }

    fun submit(ready: ReceiptState, send: ((Boolean) -> Unit) -> Unit) {
        if (ready.loading || ready.busy || ready.blocked || ready.confirmed || ready.completed.isNotEmpty()) return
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
