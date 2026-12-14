package io.github.isatten.doorbellus.net

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * The answers of [read], asked at once and then every [everyMs] for as long as the flow is
 * collected. The wait starts once the collector has taken the last answer.
 */
fun <T> polled(everyMs: Long, read: suspend () -> T): Flow<T> = flow {
    while (true) {
        emit(read())
        delay(everyMs)
    }
}
