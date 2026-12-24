package com.pongbot.controller.util

/** Runs [block] holding the lock that guards the aim model's caches. */
expect fun <T> withCacheLock(block: () -> T): T
