package com.pongbot.controller.util

private val cacheLock = Any()

actual fun <T> withCacheLock(block: () -> T): T = synchronized(cacheLock, block)
