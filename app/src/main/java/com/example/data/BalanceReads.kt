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
    inner class Read internal constructor(private val party: String?) {
        internal val newer = mutableMapOf<String, Balance?>()

        internal fun remember(key: String, balance: Balance?) {
            if (party == null || party == key) newer[key] = balance
        }

        // Called under the owning BalanceReads monitor, including the final UI update.
        internal fun current(key: String, fallback: Balance?): Balance? =
            if (newer.containsKey(key)) newer[key] else fallback
    }

    private val pending = mutableListOf<Read>()

    @Synchronized
    fun start(party: String? = null): Read = Read(party).also { pending.add(it) }

    // Delivery observes every accepted amount, even from a detail already in flight.
    // It never publishes back into the read order or outlives the Main callback.
    @Synchronized
    fun observeDelivery(): Read = Read(null).also { pending.add(0, it) }

    @Synchronized
    fun finish(read: Read) {
        pending.remove(read)
    }

    @Synchronized
    fun payment(id: String, balance: Balance?) {
        pending.forEach { it.remember(id, balance) }
    }

    // A payment follow-up can concern a party outside the loaded page. Resolve
    // the same ordered observation for its caller and for all older reads.
    @Synchronized
    fun publishBalance(read: Read, key: String, observed: Balance?, commit: (Balance?) -> Boolean): Balance? {
        val current = read.current(key, observed)
        if (!commit(current)) return null
        forward(read, key, current)
        return current
    }

    private fun forward(read: Read, key: String, balance: Balance?) {
        for (older in pending) {
            if (older === read) break
            older.remember(key, balance)
        }
    }

    // Caller holds this monitor through the corresponding repository or UI commit.
    fun resolve(read: Read, rows: List<Row>): List<Row> = rows.map { row ->
        val key = id(row)
        if (read.newer.containsKey(key)) replace(row, read.newer[key]) else row
    }

    // Resolve and publish together so a receipt cannot interleave the two.
    @Synchronized
    fun <T> publish(read: Read, rows: List<Row>, commit: (List<Row>) -> T): T {
        val current = resolve(read, rows)
        // A rejected directory publication must not influence older reads.
        val result = commit(current)
        if (pending.firstOrNull() !== read) {
            for (row in current) forward(read, id(row), amount(row))
        }
        return result
    }
}
