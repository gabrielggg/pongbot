package com.pongbot.controller.util

import platform.Foundation.NSRecursiveLock

private val cacheLock = NSRecursiveLock()

actual fun <T> withCacheLock(block: () -> T): T {
    cacheLock.lock()
    try {
        return block()
    } finally {
        cacheLock.unlock()
    }
}
