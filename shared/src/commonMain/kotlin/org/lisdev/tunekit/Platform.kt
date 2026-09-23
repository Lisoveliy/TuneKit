package org.lisdev.tunekit

interface Platform {
    val name: String
}

expect fun getPlatform(): Platform