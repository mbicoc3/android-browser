package com.example.feature.collections.ui

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import coil.ImageLoader
import coil.memory.MemoryCache
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Dedicated memory-bounded Coil [ImageLoader] tuned for Collection thumbnails:
 * - Zero disk cache (temporary thumbnails only, preserving storage)
 * - RGB_565 + hardware bitmaps where supported for fast grid scrolling
 * - Bounded HTTP pool & memory cache to keep scrolling smooth on large collections
 */
internal object CollectionThumbnailLoader {

    @Volatile
    private var sharedLoader: ImageLoader? = null

    fun getOrCreate(context: Context): ImageLoader {
        return sharedLoader ?: synchronized(this) {
            sharedLoader ?: buildLoader(context.applicationContext).also { sharedLoader = it }
        }
    }

    private fun buildLoader(appContext: Context): ImageLoader {
        val dispatcher = Dispatcher().apply {
            maxRequests = 12
            maxRequestsPerHost = 6
        }
        val okHttp = OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .connectionPool(ConnectionPool(8, 60, TimeUnit.SECONDS))
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

        return ImageLoader.Builder(appContext)
            .okHttpClient(okHttp)
            .allowRgb565(true)
            .allowHardware(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            .crossfade(140)
            .diskCachePolicy(CachePolicy.DISABLED)
            .memoryCache {
                MemoryCache.Builder(appContext)
                    .maxSizePercent(0.10)
                    .weakReferencesEnabled(false)
                    .build()
            }
            .build()
    }
}

@Composable
internal fun rememberCollectionThumbnailLoader(): ImageLoader {
    val context = LocalContext.current.applicationContext
    return remember(context) { CollectionThumbnailLoader.getOrCreate(context) }
}

@Composable
internal fun rememberOptimizedThumbnailRequest(
    imageUrl: String,
    maxDimensionPx: Int = 280
): ImageRequest {
    val context = LocalContext.current.applicationContext
    return remember(imageUrl, maxDimensionPx, context) {
        ImageRequest.Builder(context)
            .data(imageUrl)
            .size(maxDimensionPx, maxDimensionPx)
            .precision(Precision.INEXACT)
            .scale(Scale.FILL)
            .bitmapConfig(Bitmap.Config.RGB_565)
            .diskCachePolicy(CachePolicy.DISABLED)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .crossfade(140)
            .build()
    }
}
