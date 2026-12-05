package com.example.feature.shield.engine

import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/**
 * Abstraction over optional native `adblock-rust` JNI evaluation for [OrbitFilterEngine]
 * so unit tests can exercise native-active and Kotlin-fallback code paths deterministically.
 */
interface NativeAdblockBackend {
    fun isAvailable(): Boolean
    fun rebuildEngine(serializedRules: String): Boolean
    fun checkNetworkUrl(url: String, sourceUrl: String, requestType: String): Boolean?
    fun cosmeticCssForUrl(url: String): String?
    fun releaseEngine()
}

/**
 * Optional JNI bridge for Brave's open-source `adblock-rust` crate (`native/adblock-rust/`).
 * When `liborbit_adblock_rust.so` is bundled by an NDK+Rust CI build, Orbit delegates rule matching
 * and cosmetic selector resolution to native Rust using a read-write lock around native pointers;
 * otherwise it falls back seamlessly to [OrbitFilterEngine] in pure Kotlin with zero crash risk.
 */
object NativeAdblockBridge : NativeAdblockBackend {

    private val engineLock = ReentrantReadWriteLock()

    @Volatile
    private var loadAttempted = false

    @Volatile
    private var nativeLoaded = false

    @Volatile
    private var engineHandle: Long = 0L

    override fun isAvailable(): Boolean {
        ensureLoaded()
        return nativeLoaded
    }

    private fun ensureLoaded() {
        if (loadAttempted) return
        synchronized(this) {
            if (loadAttempted) return
            loadAttempted = true
            nativeLoaded = runCatching {
                System.loadLibrary("orbit_adblock_rust")
                true
            }.getOrDefault(false)
        }
    }

    override fun rebuildEngine(serializedRules: String): Boolean {
        if (!isAvailable()) return false
        return engineLock.write {
            runCatching {
                if (engineHandle != 0L) {
                    nativeDestroyEngine(engineHandle)
                    engineHandle = 0L
                }
                engineHandle = nativeCreateEngine(serializedRules)
                engineHandle != 0L
            }.getOrDefault(false)
        }
    }

    override fun checkNetworkUrl(url: String, sourceUrl: String, requestType: String): Boolean? {
        if (!isAvailable()) return null
        return engineLock.read {
            val handle = engineHandle
            if (handle == 0L) return@read null
            runCatching { nativeShouldBlock(handle, url, sourceUrl, requestType) }.getOrNull()
        }
    }

    override fun cosmeticCssForUrl(url: String): String? {
        if (!isAvailable()) return null
        return engineLock.read {
            val handle = engineHandle
            if (handle == 0L) return@read null
            runCatching { nativeCosmeticCss(handle, url) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
        }
    }

    override fun releaseEngine() {
        if (!isAvailable()) return
        engineLock.write {
            if (engineHandle != 0L) {
                runCatching { nativeDestroyEngine(engineHandle) }
                engineHandle = 0L
            }
        }
    }

    @JvmStatic
    private external fun nativeCreateEngine(rulesText: String): Long

    @JvmStatic
    private external fun nativeShouldBlock(
        handle: Long,
        url: String,
        sourceUrl: String,
        requestType: String
    ): Boolean

    @JvmStatic
    private external fun nativeCosmeticCss(handle: Long, url: String): String

    @JvmStatic
    private external fun nativeDestroyEngine(handle: Long)
}
