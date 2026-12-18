package com.hkm.antigravity.browser

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.util.Base64
import android.view.inputmethod.InputContentInfo
import android.webkit.MimeTypeMap
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * Reads image payloads from Android's system Clipboard or keyboard InputContentInfo
 * so they can be dispatched as genuine DOM File paste events inside GeckoView.
 */
object ClipboardImageHelper {
    private const val MAX_IMAGE_BYTES = 20 * 1024 * 1024 // 20 MB cap to avoid OOM across bridge

    data class PastedImagePayload(
        val base64: String,
        val mimeType: String,
        val fileName: String
    ) {
        fun toBridgeMessage(): JSONObject = JSONObject().apply {
            put("type", "pasteImage")
            put("base64", base64)
            put("mimeType", mimeType)
            put("fileName", fileName)
        }
    }

    fun hasClipboardImage(context: Context): Boolean {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
        val clip = runCatching { cm.primaryClip }.getOrNull() ?: return false
        val desc = clip.description ?: return false
        for (i in 0 until desc.mimeTypeCount) {
            if (desc.getMimeType(i).startsWith("image/", ignoreCase = true)) {
                return true
            }
        }
        for (i in 0 until clip.itemCount) {
            val uri = clip.getItemAt(i).uri ?: continue
            val resolvedMime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
            if (resolvedMime?.startsWith("image/", ignoreCase = true) == true) {
                return true
            }
        }
        return false
    }

    fun clipboardHasNonEmptyText(context: Context): Boolean {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
        val clip = runCatching { cm.primaryClip }.getOrNull() ?: return false
        for (i in 0 until clip.itemCount) {
            val item = clip.getItemAt(i)
            val txt = item.text
            if (!txt.isNullOrBlank()) return true
            if (!item.htmlText.isNullOrBlank()) return true
        }
        return false
    }

    fun readClipboardImage(context: Context): PastedImagePayload? {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
        val clip = runCatching { cm.primaryClip }.getOrNull() ?: return null
        val desc = clip.description

        var declaredImageMime: String? = null
        if (desc != null) {
            for (i in 0 until desc.mimeTypeCount) {
                val m = desc.getMimeType(i)
                if (m.startsWith("image/", ignoreCase = true) && !m.endsWith("/*")) {
                    declaredImageMime = m
                    break
                }
            }
        }

        for (i in 0 until clip.itemCount) {
            val uri = clip.getItemAt(i).uri ?: continue
            val mime = resolveImageMime(context, uri, declaredImageMime) ?: continue
            val bytes = readUriBytes(context, uri) ?: continue
            val fileName = resolveFileName(context, uri, mime)
            return PastedImagePayload(
                base64 = Base64.encodeToString(bytes, Base64.NO_WRAP),
                mimeType = mime,
                fileName = fileName
            )
        }
        return null
    }

    fun readInputContent(context: Context, info: InputContentInfo, flags: Int): PastedImagePayload? {
        val grantFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
            android.view.inputmethod.InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION
        } else {
            1
        }
        var granted = false
        if ((flags and grantFlag) != 0) {
            granted = runCatching {
                info.requestPermission()
                true
            }.getOrDefault(false)
        }

        return try {
            val desc = info.description
            var declaredMime: String? = null
            for (i in 0 until desc.mimeTypeCount) {
                val m = desc.getMimeType(i)
                if (m.startsWith("image/", ignoreCase = true)) {
                    declaredMime = m
                    break
                }
            }
            val uri = info.contentUri
            val mime = resolveImageMime(context, uri, declaredMime) ?: return null
            val bytes = readUriBytes(context, uri) ?: return null
            val fileName = resolveFileName(context, uri, mime)
            PastedImagePayload(
                base64 = Base64.encodeToString(bytes, Base64.NO_WRAP),
                mimeType = mime,
                fileName = fileName
            )
        } finally {
            if (granted) {
                runCatching { info.releasePermission() }
            }
        }
    }

    private fun resolveImageMime(context: Context, uri: Uri, fallbackMime: String?): String? {
        val fromResolver = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        val candidate = when {
            fromResolver?.startsWith("image/", ignoreCase = true) == true -> fromResolver
            fallbackMime?.startsWith("image/", ignoreCase = true) == true -> fallbackMime
            else -> null
        } ?: return null
        return if (candidate == "image/*") "image/png" else candidate.lowercase()
    }

    private fun readUriBytes(context: Context, uri: Uri): ByteArray? {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                readCappedBytes(stream)
            }
        }.getOrNull()
    }

    private fun readCappedBytes(input: InputStream): ByteArray? {
        val buffer = ByteArrayOutputStream()
        val chunk = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(chunk)
            if (read <= 0) break
            total += read
            if (total > MAX_IMAGE_BYTES) return null
            buffer.write(chunk, 0, read)
        }
        return if (total > 0) buffer.toByteArray() else null
    }

    private fun resolveFileName(context: Context, uri: Uri, mimeType: String): String {
        var display: String? = null
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) display = c.getString(idx)
                }
            }
        }
        val cleaned = display
            ?.trim()
            ?.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            ?.takeIf { it.isNotBlank() }
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType) ?: "png"
        return when {
            cleaned != null && cleaned.contains('.') -> cleaned
            cleaned != null -> "$cleaned.$ext"
            else -> "pasted_${System.currentTimeMillis()}.$ext"
        }
    }
}
