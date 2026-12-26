package com.example.data

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * A directory, search and detail can overlap. Each pending read only needs
 * balances observed by newer requests while it was away, including receipts
 * for a party that has never been on the loaded page. No session cache.
 */
internal class BalanceReads<Row, Balance>(
    private val directory: DirectoryAccess,
    private val id: (Row) -> String,
    private val amount: (Row) -> Balance?,
    private val replace: (Row, Balance?) -> Row
) {
    inner class Read internal constructor(private val party: String?) {
        internal val newer = mutableMapOf<String, Balance?>()

        internal var revision = directory.start()

        internal fun remember(key: String, balance: Balance?, acceptedAt: Long) {
            if (revision != acceptedAt) {
                newer.clear()
                revision = acceptedAt
            }
            if (party == null || party == key) newer[key] = balance
        }

        // Called under the owning BalanceReads monitor, including the final UI update.
        internal fun current(key: String, fallback: Balance?): Balance? =
            if (revision == directory.start() && newer.containsKey(key)) newer[key] else fallback
    }

    private val pending = mutableListOf<Read>()
    private val changes = MutableStateFlow(0L)

    // A list can turn the page before Main receives the redacted row. Keep only
    // the latest change per ID until Main drains it, never a session balance cache.
    suspend fun collectChanges(update: (Long, Map<String, Balance?>) -> Unit) {
        val read = observeDelivery()
        try {
            changes.collect {
                synchronized(this) {
                    directory.ifCurrent(read.revision) {
                        if (read.newer.isNotEmpty()) update(read.revision, read.newer)
                    }
                    read.newer.clear()
                }
            }
        } finally {
            finish(read)
        }
    }

    @Synchronized
    fun start(party: String? = null): Read = Read(party).also { pending.add(it) }

    // Delivery observes every accepted amount, even from a detail already in flight.
    // It never publishes back into the read order. Callers finish it on completion or cancellation.
    @Synchronized
    fun observeDelivery(party: String? = null): Read = Read(party).also { pending.add(0, it) }

    @Synchronized
    fun finish(read: Read) {
        pending.remove(read)
    }

    @Synchronized
    fun payment(id: String, balance: Balance?) {
        val revision = directory.start()
        pending.forEach { it.remember(id, balance, revision) }
        changes.value++
    }

    // A payment follow-up can concern a party outside the loaded page. Resolve
    // the same ordered observation for its caller and for all older reads.
    @Synchronized
    fun publishBalance(read: Read, key: String, observed: Balance?, commit: (Balance?) -> Boolean): Balance? {
        val revision = directory.start()
        val current = read.current(key, observed)
        if (!commit(current)) return null
        forward(read, key, current, revision)
        changes.value++
        return current
    }

    private fun forward(read: Read, key: String, balance: Balance?, revision: Long) {
        for (older in pending) {
            if (older === read) break
            older.remember(key, balance, revision)
        }
    }

    // Caller holds this monitor through the corresponding repository or UI commit.
    fun resolve(read: Read, rows: List<Row>): List<Row> = rows.map { row ->
        val key = id(row)
        if (read.revision == directory.start() && read.newer.containsKey(key)) replace(row, read.newer[key]) else row
    }

    // Resolve and publish together so a receipt cannot interleave the two.
    @Synchronized
    fun <T> publish(read: Read, rows: List<Row>, commit: (List<Row>) -> T): T {
        val revision = directory.start()
        val current = resolve(read, rows)
        // A rejected directory publication must not influence older reads.
        val result = commit(current)
        if (pending.firstOrNull() !== read) {
            for (row in current) forward(read, id(row), amount(row), revision)
            changes.value++
        }
        return result
    }
}
