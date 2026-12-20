package com.example.data

import com.example.model.Supplier
import com.example.model.SupplierBalance

/**
 * A directory, search and detail can overlap. Each pending read only needs
 * balances observed by newer requests while it was away, including receipts
 * for a supplier that has never been on the loaded page. No session cache.
 */
internal class SupplierBalanceReads {
    class Read internal constructor() {
        internal val newer = mutableMapOf<String, SupplierBalance?>()
    }

    private val pending = mutableListOf<Read>()

    @Synchronized
    fun start(): Read = Read().also { pending.add(it) }

    @Synchronized
    fun finish(read: Read) {
        pending.remove(read)
    }

    @Synchronized
    fun payment(id: String, balance: SupplierBalance?) {
        pending.forEach { it.newer[id] = balance }
    }

    // Resolve and publish together so a receipt cannot interleave the two.
    @Synchronized
    fun <T> publish(read: Read, rows: List<Supplier>, commit: (List<Supplier>) -> T): T {
        val current = rows.map { supplier ->
            if (read.newer.containsKey(supplier.id)) supplier.withBalance(read.newer[supplier.id]) else supplier
        }
        for (older in pending) {
            if (older === read) break
            for (supplier in current) {
                older.newer[supplier.id] = SupplierBalance(supplier.balanceOwedExact, supplier.advancesExact)
            }
        }
        return commit(current)
    }
}
