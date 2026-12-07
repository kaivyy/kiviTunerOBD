package com.kaivylabs.kivitunerobd.core.result

/** Represents the outcome of an application or diagnostic operation without throwing across boundaries. */
sealed interface AppResult<out T> {
    data class Success<out T>(val value: T) : AppResult<T>
    data class Failure(
        val message: String,
        val cause: Throwable? = null
    ) : AppResult<Nothing>
}
