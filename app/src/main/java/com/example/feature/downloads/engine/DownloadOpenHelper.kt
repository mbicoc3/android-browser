package com.example.feature.downloads.engine

import android.app.Activity
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.example.core.database.entity.DownloadEntity
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

data class DownloadOpenAppOption(
    val packageName: String,
    val activityName: String,
    val label: String,
    val icon: Drawable?,
    val isDefault: Boolean = false
) {
    val componentName: ComponentName
        get() = ComponentName(packageName, activityName)
}

data class PreparedDownloadFile(
    val uri: Uri,
    val mimeType: String,
    val displayName: String,
    val isApk: Boolean,
    val isExtension: Boolean
)

sealed interface DownloadOpenResult {
    data object Opened : DownloadOpenResult
    data class ChooseApp(
        val file: PreparedDownloadFile,
        val apps: List<DownloadOpenAppOption>
    ) : DownloadOpenResult
    data class InstallExtension(
        val uri: Uri,
        val displayName: String
    ) : DownloadOpenResult
    data object FileMissing : DownloadOpenResult
    data class NoViewerApp(
        val mimeType: String,
        val displayName: String,
        val isApk: Boolean
    ) : DownloadOpenResult
    data class Error(val message: String) : DownloadOpenResult
}

object DownloadOpenHelper {

    const val MIME_APK = DownloadMimeResolver.MIME_APK
    const val MIME_XPI = DownloadMimeResolver.MIME_XPI
    private const val OPEN_CACHE_DIR = "open_cache"
    private const val OPEN_CACHE_MAX_AGE_MS = 24L * 60L * 60L * 1000L
    private const val COPY_BUFFER_SIZE = 64 * 1024

    fun extractExtension(nameOrPath: String): String = DownloadMimeResolver.extractExtension(nameOrPath)

    fun sniffMimeFromBytes(bytes: ByteArray, length: Int = bytes.size): String? =
        DownloadMimeResolver.sniffMimeFromBytes(bytes, length)

    fun resolveEffectiveMimeType(
        fileName: String,
        localPath: String = "",
        resolverMime: String? = null,
        storedMime: String? = null,
        sniffedMime: String? = null,
        contentDisplayName: String? = null
    ): String = DownloadMimeResolver.resolveEffectiveMimeType(
        fileName = fileName,
        localPath = localPath,
        resolverMime = resolverMime,
        storedMime = storedMime,
        sniffedMime = sniffedMime,
        contentDisplayName = contentDisplayName
    )

    fun prepareDownloadForOpen(context: Context, entity: DownloadEntity): Result<PreparedDownloadFile> =
        runCatching {
            val rawPath = entity.localPath.trim()
            if (rawPath.isBlank()) throw DownloadMissingException()

            val isContentUri = rawPath.startsWith("content://", ignoreCase = true)
            val sourceUri = if (isContentUri) Uri.parse(rawPath) else null
            val sourceFile = if (!isContentUri) File(rawPath) else null

            if (sourceFile != null && (!sourceFile.exists() || !sourceFile.isFile)) {
                throw DownloadMissingException()
            }

            val contentDisplayName = if (sourceUri != null) queryDisplayName(context, sourceUri) else null
            val resolverMime = if (sourceUri != null) {
                runCatching { context.contentResolver.getType(sourceUri) }.getOrNull()
            } else null

            val rawDisplayName = entity.fileName.ifBlank {
                contentDisplayName ?: sourceFile?.name ?: "download"
            }
            val hasUsefulExt = DownloadMimeResolver.mimeFromExtension(extractExtension(rawDisplayName)) != null ||
                DownloadMimeResolver.mimeFromExtension(extractExtension(contentDisplayName.orEmpty())) != null ||
                DownloadMimeResolver.mimeFromExtension(extractExtension(rawPath)) != null

            val shouldSniff = !hasUsefulExt &&
                DownloadMimeResolver.isGenericMime(resolverMime) &&
                DownloadMimeResolver.isGenericMime(entity.mimeType)

            val sniffedMime = readMagicBytesIfNeeded(
                context = context,
                sourceUri = sourceUri,
                sourceFile = sourceFile,
                shouldSniff = shouldSniff
            )
            if (sourceUri != null && !shouldSniff) {
                val readable = runCatching {
                    context.contentResolver.openAssetFileDescriptor(sourceUri, "r")?.use { true } ?: false
                }.getOrDefault(false)
                if (!readable) throw DownloadMissingException()
            }

            val effectiveMime = resolveEffectiveMimeType(
                fileName = rawDisplayName,
                localPath = rawPath,
                resolverMime = resolverMime,
                storedMime = entity.mimeType,
                sniffedMime = sniffedMime,
                contentDisplayName = contentDisplayName
            )

            val displayNameWithExt = DownloadMimeResolver.ensureExtension(rawDisplayName, effectiveMime)
            val lowerName = displayNameWithExt.lowercase()
            val isApk = effectiveMime == MIME_APK || lowerName.endsWith(".apk")
            val isExtension = effectiveMime == MIME_XPI || lowerName.endsWith(".xpi")
            val finalMime = when {
                isApk -> MIME_APK
                isExtension -> MIME_XPI
                else -> effectiveMime
            }

            val shareableUri = resolveShareableUri(
                context = context,
                entity = entity,
                sourceUri = sourceUri,
                sourceFile = sourceFile,
                displayName = displayNameWithExt,
                isApk = isApk,
                isExtension = isExtension,
                wasSniffed = sniffedMime != null
            ) ?: throw DownloadMissingException()

            PreparedDownloadFile(
                uri = shareableUri,
                mimeType = finalMime,
                displayName = displayNameWithExt,
                isApk = isApk,
                isExtension = isExtension
            )
        }

    fun openPreparedFile(
        context: Context,
        prepared: PreparedDownloadFile,
        alwaysShowPicker: Boolean = false
    ): DownloadOpenResult {
        if (prepared.isExtension) {
            return DownloadOpenResult.InstallExtension(prepared.uri, prepared.displayName)
        }

        val apps = queryViewerApps(context, prepared.uri, prepared.mimeType)
        if (apps.isEmpty()) {
            return DownloadOpenResult.NoViewerApp(
                mimeType = prepared.mimeType,
                displayName = prepared.displayName,
                isApk = prepared.isApk
            )
        }

        if (!alwaysShowPicker) {
            val defaultApp = apps.firstOrNull { it.isDefault }
            if (defaultApp != null && !prepared.isApk) {
                return if (launchWithApp(context, prepared, defaultApp)) {
                    DownloadOpenResult.Opened
                } else {
                    DownloadOpenResult.ChooseApp(prepared, apps)
                }
            }
            if (apps.size == 1) {
                return if (launchWithApp(context, prepared, apps.first())) {
                    DownloadOpenResult.Opened
                } else {
                    DownloadOpenResult.Error("Unable to open with ${apps.first().label}")
                }
            }
        }

        return DownloadOpenResult.ChooseApp(prepared, apps)
    }

    fun buildViewIntent(
        context: Context,
        prepared: PreparedDownloadFile,
        target: DownloadOpenAppOption? = null
    ): Intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(prepared.uri, prepared.mimeType)
        clipData = ClipData.newRawUri(prepared.displayName, prepared.uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (target != null) {
            component = target.componentName
        }
        if (context !is Activity) {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun launchWithApp(
        context: Context,
        prepared: PreparedDownloadFile,
        app: DownloadOpenAppOption
    ): Boolean {
        runCatching {
            context.grantUriPermission(
                app.packageName,
                prepared.uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        val intent = buildViewIntent(context, prepared, app)
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun buildShareChooserIntent(context: Context, prepared: PreparedDownloadFile): Intent {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = prepared.mimeType
            putExtra(Intent.EXTRA_STREAM, prepared.uri)
            putExtra(Intent.EXTRA_TITLE, prepared.displayName)
            clipData = ClipData.newRawUri(prepared.displayName, prepared.uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(sendIntent, prepared.displayName).apply {
            clipData = ClipData.newRawUri(prepared.displayName, prepared.uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    fun sharePreparedFile(context: Context, prepared: PreparedDownloadFile): Boolean =
        runCatching {
            context.startActivity(buildShareChooserIntent(context, prepared))
            true
        }.getOrDefault(false)

    fun queryViewerApps(
        context: Context,
        uri: Uri,
        mimeType: String
    ): List<DownloadOpenAppOption> {
        val pm = context.packageManager
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val defaultResolved = resolveDefaultActivity(pm, viewIntent)
        val rawMatches = queryActivitiesCompat(pm, viewIntent)
        val ownPackage = context.packageName
        val seen = HashSet<String>()
        val result = ArrayList<DownloadOpenAppOption>()

        for (info in rawMatches) {
            val activityInfo = info.activityInfo ?: continue
            val pkg = activityInfo.packageName ?: continue
            val name = activityInfo.name ?: continue
            if (pkg == ownPackage || !activityInfo.exported) continue
            if (!seen.add("$pkg/$name")) continue
            val label = runCatching { info.loadLabel(pm).toString() }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: pkg
            val icon = runCatching { info.loadIcon(pm) }.getOrNull()
            val isDefault = defaultResolved != null &&
                defaultResolved.first == pkg &&
                defaultResolved.second == name
            result.add(
                DownloadOpenAppOption(
                    packageName = pkg,
                    activityName = name,
                    label = label,
                    icon = icon,
                    isDefault = isDefault
                )
            )
        }

        return result.sortedWith(
            compareByDescending<DownloadOpenAppOption> { it.isDefault }.thenBy { it.label.lowercase() }
        )
    }

    private fun resolveShareableUri(
        context: Context,
        entity: DownloadEntity,
        sourceUri: Uri?,
        sourceFile: File?,
        displayName: String,
        isApk: Boolean,
        isExtension: Boolean,
        wasSniffed: Boolean
    ): Uri? {
        val authority = "${context.packageName}.fileprovider"
        if (sourceFile != null) {
            return runCatching {
                FileProvider.getUriForFile(context, authority, sourceFile)
            }.getOrElse {
                val staged = stageFileToOpenCache(context, null, sourceFile, entity.id, displayName)
                    ?: throw it
                FileProvider.getUriForFile(context, authority, staged)
            }
        }

        val uri = sourceUri ?: return null
        val host = uri.authority.orEmpty()
        val isMediaStore = host == MediaStore.AUTHORITY || host.endsWith(".media.documents")
        val isOwnFileProvider = host == authority
        val needsStaging = !isOwnFileProvider && (!isMediaStore || isApk || isExtension || wasSniffed)

        if (needsStaging) {
            val staged = stageFileToOpenCache(context, uri, null, entity.id, displayName)
            if (staged != null) {
                runCatching {
                    return FileProvider.getUriForFile(context, authority, staged)
                }
            }
        }
        return uri
    }

    internal fun stageFileToOpenCache(
        context: Context,
        sourceUri: Uri?,
        sourceFile: File?,
        downloadId: Long,
        displayName: String
    ): File? {
        if (sourceFile == null && sourceUri == null) return null

        val cacheRoot = File(context.cacheDir, OPEN_CACHE_DIR).apply { mkdirs() }
        val safeName = DownloadFolderHelper.sanitizeFileName(displayName)
        val digest = shortHash("${downloadId}_${sourceUri ?: sourceFile?.absolutePath}_$safeName")
        val target = File(cacheRoot, "${digest}_$safeName")

        pruneOpenCache(cacheRoot, keep = target)

        val expectedSize = sourceFile?.length()
            ?: sourceUri?.let { queryFileSize(context, it) }
            ?: -1L
        if (target.exists() && target.length() > 0L && (expectedSize <= 0L || target.length() == expectedSize)) {
            target.setLastModified(System.currentTimeMillis())
            return target
        }

        return runCatching {
            val tmp = File(cacheRoot, "${target.name}.tmp")
            val input = when {
                sourceFile != null -> sourceFile.inputStream()
                sourceUri != null -> context.contentResolver.openInputStream(sourceUri)
                else -> null
            } ?: return null
            input.use { stream ->
                FileOutputStream(tmp).use { output ->
                    stream.copyTo(output, COPY_BUFFER_SIZE)
                    output.flush()
                }
            }
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            target
        }.getOrNull()
    }

    private fun pruneOpenCache(cacheRoot: File, keep: File) {
        val now = System.currentTimeMillis()
        cacheRoot.listFiles()?.forEach { file ->
            if (file == keep) return@forEach
            if (now - file.lastModified() > OPEN_CACHE_MAX_AGE_MS) {
                runCatching { file.delete() }
            }
        }
    }

    private fun readMagicBytesIfNeeded(
        context: Context,
        sourceUri: Uri?,
        sourceFile: File?,
        shouldSniff: Boolean
    ): String? {
        if (!shouldSniff) return null
        return runCatching {
            val buffer = ByteArray(DownloadMimeResolver.SNIFF_BYTES)
            val stream = when {
                sourceFile != null -> sourceFile.inputStream()
                sourceUri != null -> context.contentResolver.openInputStream(sourceUri)
                else -> null
            } ?: throw DownloadMissingException()
            stream.use {
                val read = it.read(buffer)
                if (read > 0) sniffMimeFromBytes(buffer, read) else null
            }
        }.getOrElse { err ->
            if (err is DownloadMissingException) throw err
            null
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0)?.takeIf { it.isNotBlank() } else null
            }
    }.getOrNull()

    private fun queryFileSize(context: Context, uri: Uri): Long = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else -1L
            } ?: -1L
    }.getOrDefault(-1L)

    @Suppress("DEPRECATION")
    private fun queryActivitiesCompat(pm: PackageManager, intent: Intent): List<ResolveInfo> {
        val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(
                intent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
            )
        } else {
            pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }
        if (list.isNotEmpty()) return list
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(
                intent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong())
            )
        } else {
            pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveDefaultActivity(pm: PackageManager, intent: Intent): Pair<String, String>? {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.resolveActivity(
                intent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
            )
        } else {
            pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }?.activityInfo ?: return null
        val pkg = info.packageName ?: return null
        val name = info.name ?: return null
        if (pkg == "android" || pkg.contains("intentresolver", ignoreCase = true)) return null
        return pkg to name
    }

    private fun shortHash(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return buildString(12) {
            for (i in 0 until 6) {
                append("%02x".format(digest[i]))
            }
        }
    }

    internal class DownloadMissingException : Exception("Downloaded file not found")
}
