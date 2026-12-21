package com.pongbot.controller.util

import kotlin.time.TimeSource

private val appStart = TimeSource.Monotonic.markNow()

/** Milliseconds since the app started, never going back: like Android's SystemClock.uptimeMillis(). */
fun uptimeMillis(): Long = appStart.elapsedNow().inWholeMilliseconds
