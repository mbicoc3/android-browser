package com.example.core.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Immutable
data class LocalFileSnapshot(
    val file: File,
    val lengthBytes: Long,
    val lastModifiedMs: Long
)

internal fun resolveLocalFileSnapshot(path: String): LocalFileSnapshot? {
    if (!path.startsWith("/")) return null
    val candidate = File(path)
    if (!candidate.exists() || !candidate.isFile) return null
    return LocalFileSnapshot(
        file = candidate,
        lengthBytes = candidate.length(),
        lastModifiedMs = candidate.lastModified()
    )
}

internal fun filterExistingWallpaperUris(
    uris: List<String>,
    excludePredicate: (String) -> Boolean
): List<String> = uris.filter { uri ->
    !excludePredicate(uri) && (!uri.startsWith("/") || File(uri).exists())
}

/**
 * Checks existence, byte length, and modification timestamp for a local filesystem path
 * off the main thread. Returns `null` immediately for blank or non-local URIs.
 */
@Composable
fun rememberLocalFileSnapshot(
    path: String,
    refreshKey: Any? = Unit
): LocalFileSnapshot? {
    val isLocal = path.startsWith("/")
    val snapshot by produceState<LocalFileSnapshot?>(
        initialValue = null,
        key1 = path,
        key2 = refreshKey
    ) {
        value = if (!isLocal) {
            null
        } else {
            withContext(Dispatchers.IO) {
                resolveLocalFileSnapshot(path)
            }
        }
    }
    return if (isLocal) snapshot else null
}

/**
 * Resolves a wallpaper model off the main thread when [wallpaperUri] points to a local path.
 * Non-local URIs are returned immediately on frame 1 with zero IO.
 */
@Composable
fun rememberResolvedWallpaperModel(
    wallpaperUri: String,
    fallbackModel: Any? = null
): Any? {
    val isLocal = wallpaperUri.startsWith("/")
    val resolved by produceState<Any?>(
        initialValue = if (isLocal) null else wallpaperUri,
        key1 = wallpaperUri,
        key2 = fallbackModel
    ) {
        value = if (!isLocal) {
            wallpaperUri
        } else {
            withContext(Dispatchers.IO) {
                File(wallpaperUri).takeIf { it.exists() && it.isFile } ?: fallbackModel
            }
        }
    }
    return resolved
}

/**
 * Filters out excluded entries and deleted local wallpaper files off the main thread.
 * When no candidate starts with `"/"`, the filtered list is returned immediately on frame 1.
 */
@Composable
fun rememberExistingWallpaperUris(
    uris: List<String>,
    excludePredicate: (String) -> Boolean
): List<String> {
    val candidates = remember(uris) { uris.filterNot(excludePredicate) }
    val hasLocalCandidates = remember(candidates) { candidates.any { it.startsWith("/") } }
    val resolved by produceState(
        initialValue = if (hasLocalCandidates) emptyList() else candidates,
        key1 = candidates,
        key2 = hasLocalCandidates
    ) {
        value = if (!hasLocalCandidates) {
            candidates
        } else {
            withContext(Dispatchers.IO) {
                filterExistingWallpaperUris(candidates) { false }
            }
        }
    }
    return resolved
}
