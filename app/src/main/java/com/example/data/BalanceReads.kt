package com.example.data

/**
 * A directory, search and detail can overlap. Each pending read only needs
 * balances observed by newer requests while it was away, including receipts
 * for a party that has never been on the loaded page. No session cache.
 */
internal class BalanceReads<Row, Balance>(
    private val id: (Row) -> String,
    private val amount: (Row) -> Balance?,
    private val replace: (Row, Balance?) -> Row
) {
    inner class Read internal constructor() {
        internal val newer = mutableMapOf<String, Balance?>()
    }

    private val pending = mutableListOf<Read>()

    @Synchronized
    fun start(): Read = Read().also { pending.add(it) }

    @Synchronized
    fun finish(read: Read) {
        pending.remove(read)
    }

    @Synchronized
    fun payment(id: String, balance: Balance?) {
        pending.forEach { it.newer[id] = balance }
    }

    // Resolve and publish together so a receipt cannot interleave the two.
    @Synchronized
    fun <T> publish(read: Read, rows: List<Row>, commit: (List<Row>) -> T): T {
        val current = rows.map { row ->
            val key = id(row)
            if (read.newer.containsKey(key)) replace(row, read.newer[key]) else row
        }
        for (older in pending) {
            if (older === read) break
            for (row in current) older.newer[id(row)] = amount(row)
        }
        return commit(current)
    }
}
