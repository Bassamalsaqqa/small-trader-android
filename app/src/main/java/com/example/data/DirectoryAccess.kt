package com.example.data

import com.example.data.mobile.readclient.http.HttpTransportException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A directory denial retires this party list only. A slower read that started before
 * the denial cannot restore the list or the selection in a still-valid workspace.
 */
internal class DirectoryAccess(private val clear: () -> Unit) {
    data class State(val revision: Long = 0, val denied: Boolean = false)

    private val current = MutableStateFlow(State())
    val state = current.asStateFlow()

    fun start(): Long = current.value.revision

    fun <T> check(response: Result<T>): Result<T> {
        val status = (response.exceptionOrNull() as? HttpTransportException)?.httpStatusCode
        if (status == 401 || status == 403) deny()
        return response
    }

    @Synchronized
    fun deny(expected: State? = null) {
        if (expected != null && current.value != expected) return
        current.value = State(start() + 1, true)
        clear()
    }

    // A successful edit is not permission to reopen a denied directory.
    @Synchronized
    fun ifCurrent(revision: Long, update: () -> Unit) {
        if (current.value == State(revision)) update()
    }

    @Synchronized
    fun <T> publish(revision: Long, result: () -> T): T {
        if (revision != start()) throw SecurityException("Directory access changed")
        return result().also { current.value = State(revision) }
    }
}
