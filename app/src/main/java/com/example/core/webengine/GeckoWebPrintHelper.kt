package com.example.core.webengine

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import java.io.FileOutputStream
import java.io.InputStream
import java.util.concurrent.Executors

/**
 * Bridges GeckoView's `window.print()` (`GeckoSession.PrintDelegate`) to Android's built-in
 * [PrintManager] so users can print or Save as PDF directly from any webpage using free OS APIs.
 */
internal object GeckoWebPrintHelper {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val printExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "orbit-print-adapter").apply { isDaemon = true }
    }

    fun buildPrintDelegate(
        contextProvider: () -> Context?,
        titleProvider: () -> String?
    ): GeckoSession.PrintDelegate = object : GeckoSession.PrintDelegate {
        override fun onPrint(session: GeckoSession) {
            val ctx = contextProvider() ?: return
            val jobName = sanitizeJobName(titleProvider())
            session.saveAsPdf().accept(
                { stream ->
                    if (stream != null) {
                        mainHandler.post { printPdfStream(ctx, jobName, stream) }
                    }
                },
                { _ -> }
            )
        }

        override fun onPrint(pdfStream: InputStream) {
            val ctx = contextProvider()
            if (ctx == null) {
                runCatching { pdfStream.close() }
                return
            }
            val jobName = sanitizeJobName(titleProvider())
            mainHandler.post { printPdfStream(ctx, jobName, pdfStream) }
        }

        override fun onPrintWithStatus(pdfStream: InputStream): GeckoResult<Boolean> {
            val ctx = contextProvider()
            if (ctx == null) {
                runCatching { pdfStream.close() }
                return GeckoResult.fromValue(false)
            }
            val jobName = sanitizeJobName(titleProvider())
            val result = GeckoResult<Boolean>()
            mainHandler.post {
                val started = printPdfStream(ctx, jobName, pdfStream)
                result.complete(started)
            }
            return result
        }
    }

    internal fun sanitizeJobName(rawTitle: String?): String {
        val cleaned = rawTitle?.trim()
            ?.replace(Regex("[\\r\\n\\t]+"), " ")
            ?.take(80)
            ?.takeIf { it.isNotBlank() }
        return cleaned ?: "Orbit Page"
    }

    private fun printPdfStream(context: Context, jobName: String, pdfStream: InputStream): Boolean {
        val activity = context.findActivity()
        val printContext: Context = activity ?: context
        val printManager = printContext.getSystemService(PrintManager::class.java)
        if (printManager == null) {
            runCatching { pdfStream.close() }
            return false
        }
        val adapter = StreamPdfPrintAdapter(jobName, pdfStream)
        return runCatching {
            printManager.print(jobName, adapter, PrintAttributes.Builder().build())
            true
        }.onFailure {
            adapter.closeSafely()
        }.getOrDefault(false)
    }

    private tailrec fun Context.findActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

    private class StreamPdfPrintAdapter(
        private val jobName: String,
        private val pdfStream: InputStream
    ) : PrintDocumentAdapter() {

        @Volatile
        private var cachedBytes: ByteArray? = null

        @Volatile
        private var streamClosed = false

        override fun onLayout(
            oldAttributes: PrintAttributes?,
            newAttributes: PrintAttributes?,
            cancellationSignal: CancellationSignal?,
            callback: LayoutResultCallback,
            extras: Bundle?
        ) {
            if (cancellationSignal?.isCanceled == true) {
                callback.onLayoutCancelled()
                return
            }
            val info = PrintDocumentInfo.Builder("$jobName.pdf")
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                .setPageCount(PrintDocumentInfo.PAGE_COUNT_UNKNOWN)
                .build()
            callback.onLayoutFinished(info, true)
        }

        override fun onWrite(
            pages: Array<out PageRange>?,
            destination: ParcelFileDescriptor?,
            cancellationSignal: CancellationSignal?,
            callback: WriteResultCallback
        ) {
            if (destination == null) {
                callback.onWriteFailed("Print destination unavailable")
                return
            }
            printExecutor.execute {
                try {
                    if (cancellationSignal?.isCanceled == true) {
                        callback.onWriteCancelled()
                        return@execute
                    }
                    val bytes = cachedBytes ?: pdfStream.use { it.readBytes() }.also {
                        cachedBytes = it
                        streamClosed = true
                    }
                    if (cancellationSignal?.isCanceled == true) {
                        callback.onWriteCancelled()
                        return@execute
                    }
                    FileOutputStream(destination.fileDescriptor).use { out ->
                        out.write(bytes)
                        out.flush()
                    }
                    callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                } catch (e: Exception) {
                    callback.onWriteFailed(e.message ?: "Failed to write PDF")
                }
            }
        }

        override fun onFinish() {
            cachedBytes = null
            closeSafely()
            super.onFinish()
        }

        fun closeSafely() {
            if (!streamClosed) {
                streamClosed = true
                runCatching { pdfStream.close() }
            }
        }
    }
}
