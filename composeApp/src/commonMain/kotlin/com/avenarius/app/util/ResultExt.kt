package com.avenarius.app.util

/** Explicitly acknowledges an intentionally ignored [Result] from best-effort cleanup or I/O. */
@Suppress("UnusedReceiverParameter")
internal fun Result<*>.ignoreResult() = Unit
