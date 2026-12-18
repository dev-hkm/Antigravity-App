package com.hkm.antigravity.ui.components

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.view.MenuItem
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputContentInfo
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import android.widget.EditText
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.hkm.antigravity.browser.AppNotificationHelper
import com.hkm.antigravity.browser.ClipboardImageHelper
import com.hkm.antigravity.browser.GeckoRuntimeHolder
import com.hkm.antigravity.ui.theme.AppMotion
import com.hkm.antigravity.ui.theme.appleScaleOnPress
import org.json.JSONObject
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.BasicSelectionActionDelegate
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebResponse

@Stable
class BrowserController(
    private val canGoBackProvider: () -> Boolean,
    private val canGoForwardProvider: () -> Boolean,
    private val goBackAction: () -> Unit,
    private val goForwardAction: () -> Unit,
    private val reloadAction: () -> Unit,
    private val loadHomeAction: (String) -> Unit,
    private val pasteClipboardImageAction: () -> Unit = {}
) {
    fun canGoBack(): Boolean = canGoBackProvider()
    fun canGoForward(): Boolean = canGoForwardProvider()
    fun goBack() = goBackAction()
    fun goForward() = goForwardAction()
    fun reload() = reloadAction()
    fun loadHome(homeUrl: String) = loadHomeAction(homeUrl)
    fun pasteClipboardImage() = pasteClipboardImageAction()
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun isTrustedAntigravityUri(uriString: String?): Boolean {
    if (uriString.isNullOrBlank()) return false
    val host = runCatching { Uri.parse(uriString).host?.lowercase() }.getOrNull() ?: return false
    return host == "antigravity.google" ||
        host == "antigravity.google.com" ||
        host.endsWith(".antigravity.google.com") ||
        host == "antigravity.static.usercontent.goog"
}

private class AntigravityGeckoView(
    context: Context,
    private val onCommitContentImage: (InputContentInfo, Int) -> Unit,
    private val onPasteClipboardImage: () -> Unit
) : GeckoView(context) {

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val baseIc = super.onCreateInputConnection(outAttrs) ?: return null
        val mimes = EditorInfoCompat.getContentMimeTypes(outAttrs).toMutableList()
        for (mime in listOf("image/png", "image/jpeg", "image/gif", "image/webp", "image/*")) {
            if (mime !in mimes) mimes.add(mime)
        }
        EditorInfoCompat.setContentMimeTypes(outAttrs, mimes.toTypedArray())

        return object : InputConnectionWrapper(baseIc, false) {
            override fun commitContent(
                inputContentInfo: InputContentInfo,
                flags: Int,
                opts: Bundle?
            ): Boolean {
                val hasImage = (0 until inputContentInfo.description.mimeTypeCount).any { idx ->
                    inputContentInfo.description.getMimeType(idx).startsWith("image/", ignoreCase = true)
                }
                if (hasImage) {
                    onCommitContentImage(inputContentInfo, flags)
                    return true
                }
                return super.commitContent(inputContentInfo, flags, opts)
            }

            override fun performContextMenuAction(id: Int): Boolean {
                if (id == android.R.id.paste &&
                    ClipboardImageHelper.hasClipboardImage(context) &&
                    !ClipboardImageHelper.clipboardHasNonEmptyText(context)
                ) {
                    onPasteClipboardImage()
                    return true
                }
                return super.performContextMenuAction(id)
            }
        }
    }
}

private class AntigravitySelectionActionDelegate(
    activity: Activity,
    private val onPasteClipboardImage: () -> Unit
) : BasicSelectionActionDelegate(activity, true) {

    companion object {
        private const val ACTION_PASTE_IMAGE = "com.hkm.antigravity.PASTE_IMAGE"
    }

    override fun getAllActions(): Array<String> = super.getAllActions() + ACTION_PASTE_IMAGE

    override fun isActionAvailable(id: String): Boolean {
        val editable = ((mSelection?.flags ?: 0) and
            GeckoSession.SelectionActionDelegate.FLAG_IS_EDITABLE) != 0
        if (id == ACTION_PASTE_IMAGE) {
            return editable && ClipboardImageHelper.hasClipboardImage(mActivity)
        }
        if (id == GeckoSession.SelectionActionDelegate.ACTION_PASTE && editable) {
            return super.isActionAvailable(id) || ClipboardImageHelper.hasClipboardImage(mActivity)
        }
        return super.isActionAvailable(id)
    }

    override fun prepareAction(id: String, item: MenuItem) {
        if (id == ACTION_PASTE_IMAGE) {
            item.setTitle("Paste image")
            return
        }
        super.prepareAction(id, item)
    }

    override fun performAction(id: String, item: MenuItem): Boolean {
        if (id == ACTION_PASTE_IMAGE) {
            onPasteClipboardImage()
            clearSelection()
            return true
        }
        if (id == GeckoSession.SelectionActionDelegate.ACTION_PASTE &&
            ClipboardImageHelper.hasClipboardImage(mActivity) &&
            !ClipboardImageHelper.clipboardHasNonEmptyText(mActivity)
        ) {
            onPasteClipboardImage()
            clearSelection()
            return true
        }
        return super.performAction(id, item)
    }

    override fun onShowClipboardPermissionRequest(
        session: GeckoSession,
        permission: GeckoSession.SelectionActionDelegate.ClipboardPermission
    ): GeckoResult<AllowOrDeny>? {
        if (isTrustedAntigravityUri(permission.uri)) {
            return GeckoResult.fromValue(AllowOrDeny.ALLOW)
        }
        return super.onShowClipboardPermissionRequest(session, permission)
    }
}

private class GeckoHolder {
    var view: GeckoView? = null
    var mainSession: GeckoSession? = null
    var popupSession: GeckoSession? = null
    var appliedDesktopMode: Boolean? = null
    var lastRequestedUrl: String? = null
}

private fun handleNonHttpUri(context: Context, session: GeckoSession?, rawUrl: String): Boolean {
    val uri = runCatching { Uri.parse(rawUrl) }.getOrNull() ?: return true
    if (uri.scheme.equals("intent", ignoreCase = true)) {
        val intent = runCatching { Intent.parseUri(rawUrl, Intent.URI_INTENT_SCHEME) }.getOrNull()
        if (intent != null) {
            intent.addCategory(Intent.CATEGORY_BROWSABLE)
            val launched = runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (launched) return true

            val fallbackUrl = intent.getStringExtra("browser_fallback_url")
            if (!fallbackUrl.isNullOrBlank()) {
                session?.loadUri(fallbackUrl)
            }
        }
        return true
    }

    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
    }
    return true
}

private fun isSupportedNavigationScheme(uriString: String): Boolean {
    val scheme = runCatching { Uri.parse(uriString).scheme?.lowercase() }.getOrNull() ?: return true
    return scheme == "http" ||
        scheme == "https" ||
        scheme == "about" ||
        scheme == "blob" ||
        scheme == "data" ||
        scheme == "javascript"
}

private fun createSessionSettings(accountId: String, desktop: Boolean): GeckoSessionSettings {
    return GeckoSessionSettings.Builder()
        .contextId("account_$accountId")
        .userAgentMode(
            if (desktop) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
            else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
        )
        .viewportMode(
            if (desktop) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP
            else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
        )
        .useTrackingProtection(false)
        .allowJavascript(true)
        .suspendMediaWhenInactive(false)
        .build()
}

private val uploadScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

private fun normalizeAcceptedMimeTypes(rawTypes: Array<out String>?): List<String> {
    if (rawTypes == null) return emptyList()
    val mimeMap = MimeTypeMap.getSingleton()
    return rawTypes
        .flatMap { it.split(',') }
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .mapNotNull { token ->
            when {
                token.contains('/') -> token
                token.startsWith('.') -> mimeMap.getMimeTypeFromExtension(token.removePrefix(".").lowercase())
                else -> mimeMap.getMimeTypeFromExtension(token.lowercase())
            }
        }
        .distinct()
}

private fun cleanupStaleUploadTempFiles(uploadRoot: File) {
    val cutoff = System.currentTimeMillis() - 60L * 60L * 1000L
    uploadRoot.listFiles()?.forEach { child ->
        if (child.lastModified() < cutoff) {
            child.deleteRecursively()
        }
    }
}

private fun resolveDisplayName(context: Context, uri: Uri, index: Int): String {
    var name: String? = null
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val col = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (col >= 0) {
                    name = cursor.getString(col)
                }
            }
        }
    }
    val sanitized = name
        ?.trim()
        ?.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        ?.takeIf { it.isNotBlank() }
    if (sanitized != null) return sanitized

    val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
    val ext = mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) } ?: "bin"
    return "upload_${System.currentTimeMillis()}_$index.$ext"
}

private fun materializeUploadUris(context: Context, uris: Array<Uri>): Array<Uri> {
    val uploadRoot = File(context.cacheDir, "gecko_uploads").apply { mkdirs() }
    cleanupStaleUploadTempFiles(uploadRoot)
    val batchToken = System.currentTimeMillis()
    val resolved = mutableListOf<Uri>()

    uris.forEachIndexed { index, uri ->
        if (uri.scheme.equals("file", ignoreCase = true)) {
            resolved += uri
            return@forEachIndexed
        }
        val fileName = resolveDisplayName(context, uri, index)
        val itemDir = File(uploadRoot, "${batchToken}_$index").apply { mkdirs() }
        val targetFile = File(itemDir, fileName)
        context.contentResolver.openInputStream(uri)?.use { input ->
            targetFile.outputStream().use { output ->
                input.copyTo(output)
            }
        } ?: throw IllegalStateException("Cannot open selected file stream")
        if (targetFile.exists() && targetFile.length() > 0L) {
            resolved += Uri.fromFile(targetFile)
        }
    }
    return resolved.toTypedArray()
}

private fun createPromptDelegate(
    context: Context,
    onLaunchFilePicker: (Intent, (Array<Uri>?) -> Unit) -> Boolean
): GeckoSession.PromptDelegate {
    return object : GeckoSession.PromptDelegate {
        override fun onFilePrompt(
            session: GeckoSession,
            prompt: GeckoSession.PromptDelegate.FilePrompt
        ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
            val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
            val baseIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                val accepted = normalizeAcceptedMimeTypes(prompt.mimeTypes)
                if (accepted.size == 1) {
                    type = accepted[0]
                } else {
                    type = "*/*"
                    if (accepted.size > 1) {
                        putExtra(Intent.EXTRA_MIME_TYPES, accepted.toTypedArray())
                    }
                }
                if (prompt.type == GeckoSession.PromptDelegate.FilePrompt.Type.MULTIPLE) {
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
            }
            val chooserIntent = Intent.createChooser(baseIntent, "Select file")
            val launched = onLaunchFilePicker(chooserIntent) { uris ->
                if (uris == null || uris.isEmpty()) {
                    result.complete(prompt.dismiss())
                    return@onLaunchFilePicker
                }
                uploadScope.launch {
                    val localUris = runCatching {
                        withContext(Dispatchers.IO) {
                            materializeUploadUris(context.applicationContext, uris)
                        }
                    }
                    localUris.onSuccess { readyUris ->
                        if (readyUris.isEmpty()) {
                            Toast.makeText(context, "Không đọc được tệp đã chọn.", Toast.LENGTH_SHORT).show()
                            result.complete(prompt.dismiss())
                            return@onSuccess
                        }
                        runCatching {
                            val response =
                                if (prompt.type == GeckoSession.PromptDelegate.FilePrompt.Type.MULTIPLE) {
                                    prompt.confirm(context, readyUris)
                                } else {
                                    prompt.confirm(context, readyUris[0])
                                }
                            result.complete(response)
                        }.onFailure {
                            Toast.makeText(context, "Không thể tải tệp lên.", Toast.LENGTH_SHORT).show()
                            result.complete(prompt.dismiss())
                        }
                    }.onFailure {
                        Toast.makeText(context, "Không thể truy cập tệp đã chọn.", Toast.LENGTH_SHORT).show()
                        result.complete(prompt.dismiss())
                    }
                }
            }
            if (!launched) {
                result.complete(prompt.dismiss())
            }
            return result
        }

        override fun onPopupPrompt(
            session: GeckoSession,
            prompt: GeckoSession.PromptDelegate.PopupPrompt
        ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
            return GeckoResult.fromValue(prompt.confirm(AllowOrDeny.ALLOW))
        }

        override fun onAlertPrompt(
            session: GeckoSession,
            prompt: GeckoSession.PromptDelegate.AlertPrompt
        ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
            val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
            AlertDialog.Builder(context)
                .setTitle(prompt.title ?: "Alert")
                .setMessage(prompt.message.orEmpty())
                .setPositiveButton(android.R.string.ok) { _, _ -> result.complete(prompt.dismiss()) }
                .setOnCancelListener { result.complete(prompt.dismiss()) }
                .show()
            return result
        }

        override fun onButtonPrompt(
            session: GeckoSession,
            prompt: GeckoSession.PromptDelegate.ButtonPrompt
        ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
            val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
            AlertDialog.Builder(context)
                .setTitle(prompt.title ?: "Confirm")
                .setMessage(prompt.message.orEmpty())
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    result.complete(prompt.confirm(GeckoSession.PromptDelegate.ButtonPrompt.Type.POSITIVE))
                }
                .setNegativeButton(android.R.string.cancel) { _, _ ->
                    result.complete(prompt.confirm(GeckoSession.PromptDelegate.ButtonPrompt.Type.NEGATIVE))
                }
                .setOnCancelListener { result.complete(prompt.dismiss()) }
                .show()
            return result
        }

        override fun onTextPrompt(
            session: GeckoSession,
            prompt: GeckoSession.PromptDelegate.TextPrompt
        ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
            val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
            val input = EditText(context).apply {
                setText(prompt.defaultValue.orEmpty())
            }
            AlertDialog.Builder(context)
                .setTitle(prompt.title ?: "Input")
                .setMessage(prompt.message.orEmpty())
                .setView(input)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    result.complete(prompt.confirm(input.text?.toString().orEmpty()))
                }
                .setNegativeButton(android.R.string.cancel) { _, _ ->
                    result.complete(prompt.dismiss())
                }
                .setOnCancelListener { result.complete(prompt.dismiss()) }
                .show()
            return result
        }

        override fun onChoicePrompt(
            session: GeckoSession,
            prompt: GeckoSession.PromptDelegate.ChoicePrompt
        ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
            val flatChoices = prompt.choices.filter { !it.separator }
            if (flatChoices.isEmpty()) {
                return GeckoResult.fromValue(prompt.dismiss())
            }
            val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
            val labels = flatChoices.map { it.label }.toTypedArray()

            when (prompt.type) {
                GeckoSession.PromptDelegate.ChoicePrompt.Type.MULTIPLE -> {
                    val checked = BooleanArray(flatChoices.size) { flatChoices[it].selected }
                    AlertDialog.Builder(context)
                        .setTitle(prompt.title ?: prompt.message ?: "Select")
                        .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                            checked[which] = isChecked
                        }
                        .setPositiveButton(android.R.string.ok) { _, _ ->
                            val selectedIds = flatChoices
                                .filterIndexed { idx, _ -> checked[idx] }
                                .map { it.id }
                                .toTypedArray()
                            result.complete(prompt.confirm(selectedIds))
                        }
                        .setNegativeButton(android.R.string.cancel) { _, _ ->
                            result.complete(prompt.dismiss())
                        }
                        .setOnCancelListener { result.complete(prompt.dismiss()) }
                        .show()
                }
                else -> {
                    val initialIdx = flatChoices.indexOfFirst { it.selected }
                    AlertDialog.Builder(context)
                        .setTitle(prompt.title ?: prompt.message)
                        .setSingleChoiceItems(labels, initialIdx) { dialog, which ->
                            dialog.dismiss()
                            result.complete(prompt.confirm(flatChoices[which].id))
                        }
                        .setNegativeButton(android.R.string.cancel) { _, _ ->
                            result.complete(prompt.dismiss())
                        }
                        .setOnCancelListener { result.complete(prompt.dismiss()) }
                        .show()
                }
            }
            return result
        }
    }
}

private fun handleExternalDownload(context: Context, response: WebResponse) {
    val uriStr = response.uri
    val uri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: return
    val scheme = uri.scheme?.lowercase().orEmpty()
    if (scheme != "http" && scheme != "https") {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
        return
    }
    val contentType = response.headers["content-type"] ?: response.headers["Content-Type"]
    val contentDisposition = response.headers["content-disposition"] ?: response.headers["Content-Disposition"]
    val fileName = URLUtil.guessFileName(uriStr, contentDisposition, contentType)

    val enqueued = runCatching {
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val request = DownloadManager.Request(uri).apply {
            setTitle(fileName)
            setDescription("Downloading via Antigravity")
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            if (!contentType.isNullOrBlank()) {
                setMimeType(contentType.substringBefore(';').trim())
            }
        }
        dm.enqueue(request)
        true
    }.getOrDefault(false)

    if (enqueued) {
        Toast.makeText(context, "Đang tải xuống: $fileName", Toast.LENGTH_SHORT).show()
    } else {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
    }
}

private fun openUrlExternally(context: Context, targetUrl: String) {
    val uri = runCatching { Uri.parse(targetUrl) }.getOrNull() ?: return
    val opened = runCatching {
        CustomTabsIntent.Builder()
            .setShowTitle(true)
            .build()
            .launchUrl(context, uri)
        true
    }.getOrElse {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri))
            true
        }.getOrDefault(false)
    }
    if (!opened) {
        Toast.makeText(context, "Không tìm thấy trình duyệt trên thiết bị.", Toast.LENGTH_LONG).show()
    }
}

private fun createPermissionDelegate(
    context: Context,
    notificationsEnabledProvider: () -> Boolean,
    onRequestAndroidPermissions: (Array<String>, (Boolean) -> Unit) -> Unit
): GeckoSession.PermissionDelegate {
    return object : GeckoSession.PermissionDelegate {
        override fun onContentPermissionRequest(
            session: GeckoSession,
            perm: GeckoSession.PermissionDelegate.ContentPermission
        ): GeckoResult<Int> {
            val value = when (perm.permission) {
                GeckoSession.PermissionDelegate.PERMISSION_DESKTOP_NOTIFICATION ->
                    if (notificationsEnabledProvider()) {
                        GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
                    } else {
                        GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
                    }
                GeckoSession.PermissionDelegate.PERMISSION_STORAGE_ACCESS,
                GeckoSession.PermissionDelegate.PERMISSION_PERSISTENT_STORAGE,
                GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE,
                GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE,
                GeckoSession.PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS ->
                    GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
                else -> GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
            }
            return GeckoResult.fromValue(value)
        }

        override fun onAndroidPermissionsRequest(
            session: GeckoSession,
            permissions: Array<out String>?,
            callback: GeckoSession.PermissionDelegate.Callback
        ) {
            val list = permissions?.filter { it.isNotBlank() }?.toTypedArray()
            if (list == null || list.isEmpty()) {
                callback.grant()
                return
            }
            onRequestAndroidPermissions(list) { granted ->
                if (granted) callback.grant() else callback.reject()
            }
        }

        override fun onMediaPermissionRequest(
            session: GeckoSession,
            uri: String,
            video: Array<out GeckoSession.PermissionDelegate.MediaSource>?,
            audio: Array<out GeckoSession.PermissionDelegate.MediaSource>?,
            callback: GeckoSession.PermissionDelegate.MediaCallback
        ) {
            val preferredAudio = audio?.firstOrNull {
                it.source == GeckoSession.PermissionDelegate.MediaSource.SOURCE_MICROPHONE
            } ?: audio?.firstOrNull()
            val preferredVideo = video?.firstOrNull()

            if (preferredAudio == null && preferredVideo == null) {
                callback.reject()
                return
            }

            if (preferredVideo == null && preferredAudio != null && isTrustedAntigravityUri(uri)) {
                callback.grant(null, preferredAudio)
                return
            }

            val host = runCatching { Uri.parse(uri).host }.getOrNull() ?: uri
            val needs = buildList {
                if (preferredVideo != null) add("camera")
                if (preferredAudio != null) add("microphone")
            }.joinToString(" and ")

            AlertDialog.Builder(context)
                .setTitle("Permission Request")
                .setMessage("Allow $host to access your $needs?")
                .setPositiveButton("Allow") { _, _ ->
                    callback.grant(preferredVideo, preferredAudio)
                }
                .setNegativeButton("Deny") { _, _ ->
                    callback.reject()
                }
                .setOnCancelListener {
                    callback.reject()
                }
                .show()
        }
    }
}

@Composable
fun GeckoBrowserContainer(
    modifier: Modifier = Modifier,
    accountId: String,
    url: String,
    appThemeMode: String = "system",
    webTheme: String = "dark",
    isDesktopMode: Boolean = false,
    autoConnect: Boolean = true,
    notificationsEnabled: Boolean = true,
    onControllerReady: (BrowserController) -> Unit,
    onProgressChange: (Int) -> Unit,
    onTitleChange: (String) -> Unit,
    onUrlChange: (String) -> Unit,
    onRendererCrashed: () -> Unit,
    onLaunchFilePicker: (Intent, (Array<Uri>?) -> Unit) -> Boolean,
    onRequestAndroidPermissions: (Array<String>, (Boolean) -> Unit) -> Unit = { _, cb -> cb(false) }
) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    val isWebDark = when (webTheme) {
        "dark" -> true
        "light" -> false
        else -> when (appThemeMode) {
            "dark" -> true
            "light" -> false
            else -> systemDark
        }
    }

    val currentIsWebDark by rememberUpdatedState(isWebDark)
    val currentIsDesktopMode by rememberUpdatedState(isDesktopMode)
    val currentAutoConnect by rememberUpdatedState(autoConnect)
    val currentNotificationsEnabled by rememberUpdatedState(notificationsEnabled)
    val currentOnProgressChange by rememberUpdatedState(onProgressChange)
    val currentOnTitleChange by rememberUpdatedState(onTitleChange)
    val currentOnUrlChange by rememberUpdatedState(onUrlChange)
    val currentOnRendererCrashed by rememberUpdatedState(onRendererCrashed)
    val currentOnLaunchFilePicker by rememberUpdatedState(onLaunchFilePicker)
    val currentOnRequestAndroidPermissions by rememberUpdatedState(onRequestAndroidPermissions)

    LaunchedEffect(notificationsEnabled) {
        AppNotificationHelper.notificationsEnabled = notificationsEnabled
    }

    val activePorts = remember { mutableListOf<WebExtension.Port>() }
    val holder = remember { GeckoHolder() }
    var canGoBackState by remember { mutableStateOf(false) }
    var canGoForwardState by remember { mutableStateOf(false) }
    var popupTitle by remember { mutableStateOf<String?>(null) }
    var popupUrl by remember { mutableStateOf<String?>(null) }
    var popupCanGoBack by remember { mutableStateOf(false) }
    var popupCanGoForward by remember { mutableStateOf(false) }

    fun closePopupSession() {
        val activePopup = holder.popupSession ?: return
        holder.popupSession = null
        popupTitle = null
        popupUrl = null
        popupCanGoBack = false
        popupCanGoForward = false

        val gv = holder.view
        val main = holder.mainSession
        if (gv != null && gv.session === activePopup) {
            gv.releaseSession()
        }
        runCatching { activePopup.close() }
        if (gv != null && main != null && main.isOpen) {
            gv.setSession(main)
            main.setFocused(true)
        }
        currentOnProgressChange(100)
    }

    fun buildConfigJson(): JSONObject = JSONObject().apply {
        put("isWebDark", currentIsWebDark)
        put("isDesktopMode", currentIsDesktopMode)
        put("autoConnect", currentAutoConnect)
    }

    fun pushConfigToPorts() {
        val msg = buildConfigJson()
        activePorts.forEach { port ->
            runCatching { port.postMessage(msg) }
        }
    }

    fun postPastedImage(payload: ClipboardImageHelper.PastedImagePayload) {
        val msg = payload.toBridgeMessage()
        activePorts.forEach { port ->
            runCatching { port.postMessage(msg) }
        }
        Toast.makeText(context, "Đã dán ảnh: ${payload.fileName}", Toast.LENGTH_SHORT).show()
    }

    fun pasteFromSystemClipboard() {
        uploadScope.launch {
            val payload = withContext(Dispatchers.IO) {
                ClipboardImageHelper.readClipboardImage(context.applicationContext)
            }
            if (payload != null) {
                postPastedImage(payload)
            } else {
                Toast.makeText(context, "Clipboard hiện không có ảnh.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun pasteFromInputContent(info: InputContentInfo, flags: Int) {
        uploadScope.launch {
            val payload = withContext(Dispatchers.IO) {
                ClipboardImageHelper.readInputContent(context.applicationContext, info, flags)
            }
            if (payload != null) {
                postPastedImage(payload)
            } else {
                Toast.makeText(context, "Không thể đọc ảnh đã dán.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun attachExtensionBridge(session: GeckoSession) {
        GeckoRuntimeHolder.withExtension { ext ->
            val msgDelegate = object : WebExtension.MessageDelegate {
                override fun onMessage(
                    nativeApp: String,
                    message: Any,
                    sender: WebExtension.MessageSender
                ): GeckoResult<Any>? {
                    return GeckoResult.fromValue(buildConfigJson())
                }

                override fun onConnect(port: WebExtension.Port) {
                    activePorts.add(port)
                    port.setDelegate(object : WebExtension.PortDelegate {
                        override fun onPortMessage(message: Any, port: WebExtension.Port) {
                            runCatching { port.postMessage(buildConfigJson()) }
                        }

                        override fun onDisconnect(port: WebExtension.Port) {
                            activePorts.remove(port)
                        }
                    })
                    runCatching { port.postMessage(buildConfigJson()) }
                }
            }
            session.webExtensionController.setMessageDelegate(ext, msgDelegate, "antigravity")
        }
    }

    val coverColor = remember(isWebDark) {
        if (isWebDark) AndroidColor.parseColor("#0C0E14") else AndroidColor.WHITE
    }

    LaunchedEffect(isWebDark) {
        GeckoRuntimeHolder.updatePreferredColorScheme(isWebDark)
        pushConfigToPorts()
    }

    LaunchedEffect(autoConnect) {
        pushConfigToPorts()
    }

    LaunchedEffect(isDesktopMode) {
        val main = holder.mainSession ?: return@LaunchedEffect
        if (holder.appliedDesktopMode == isDesktopMode) return@LaunchedEffect
        holder.appliedDesktopMode = isDesktopMode
        val uaMode = if (isDesktopMode) {
            GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
        } else {
            GeckoSessionSettings.USER_AGENT_MODE_MOBILE
        }
        val vpMode = if (isDesktopMode) {
            GeckoSessionSettings.VIEWPORT_MODE_DESKTOP
        } else {
            GeckoSessionSettings.VIEWPORT_MODE_MOBILE
        }
        main.settings.userAgentMode = uaMode
        main.settings.viewportMode = vpMode
        holder.popupSession?.let { popup ->
            popup.settings.userAgentMode = uaMode
            popup.settings.viewportMode = vpMode
        }
        pushConfigToPorts()
        (holder.popupSession ?: main).reload()
    }

    LaunchedEffect(url) {
        val session = holder.mainSession ?: return@LaunchedEffect
        if (url != holder.lastRequestedUrl) {
            holder.lastRequestedUrl = url
            closePopupSession()
            session.loadUri(url)
        }
    }

    Column(modifier = modifier) {
        AnimatedVisibility(
            visible = popupTitle != null,
            enter = AppMotion.softExpandEnter,
            exit = AppMotion.softExpandExit
        ) {
            Column {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.onSurface
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (popupCanGoBack) {
                            IconButton(
                                onClick = { holder.popupSession?.goBack() },
                                modifier = Modifier
                                    .size(36.dp)
                                    .appleScaleOnPress(pressedScale = 0.88f)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = "Back",
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        if (popupCanGoForward) {
                            IconButton(
                                onClick = { holder.popupSession?.goForward() },
                                modifier = Modifier
                                    .size(36.dp)
                                    .appleScaleOnPress(pressedScale = 0.88f)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                    contentDescription = "Forward",
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 6.dp)
                        ) {
                            Text(
                                text = popupTitle.orEmpty(),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val displayUrl = popupUrl.orEmpty()
                            if (displayUrl.isNotBlank()) {
                                val isSecure = displayUrl.startsWith("https://", ignoreCase = true)
                                val host = remember(displayUrl) {
                                    runCatching { Uri.parse(displayUrl).host }.getOrNull() ?: displayUrl
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (isSecure) {
                                        Icon(
                                            imageVector = Icons.Rounded.Lock,
                                            contentDescription = "HTTPS",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(11.dp)
                                        )
                                        Spacer(modifier = Modifier.width(3.dp))
                                    }
                                    Text(
                                        text = host,
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        IconButton(
                            onClick = { holder.popupSession?.reload() },
                            modifier = Modifier
                                .size(36.dp)
                                .appleScaleOnPress(pressedScale = 0.88f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Reload",
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        if (!popupUrl.isNullOrBlank()) {
                            IconButton(
                                onClick = {
                                    val target = popupUrl ?: return@IconButton
                                    openUrlExternally(context, target)
                                },
                                modifier = Modifier
                                    .size(36.dp)
                                    .appleScaleOnPress(pressedScale = 0.88f)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.OpenInBrowser,
                                    contentDescription = "Open in External Browser",
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                        IconButton(
                            onClick = { closePopupSession() },
                            modifier = Modifier
                                .size(36.dp)
                                .appleScaleOnPress(pressedScale = 0.88f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Close",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            }
        }

        AndroidView(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            factory = { viewContext ->
                val runtime = GeckoRuntimeHolder.getOrCreate(viewContext, currentIsWebDark)
                val session = GeckoSession(createSessionSettings(accountId, currentIsDesktopMode))
                holder.mainSession = session
                holder.appliedDesktopMode = currentIsDesktopMode

                val gv = AntigravityGeckoView(
                    context = viewContext,
                    onCommitContentImage = { info, flags ->
                        pasteFromInputContent(info, flags)
                    },
                    onPasteClipboardImage = {
                        pasteFromSystemClipboard()
                    }
                ).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    coverUntilFirstPaint(coverColor)
                }
                holder.view = gv

                val activity = viewContext.findActivity()
                val selectionActionDelegate = activity?.let {
                    AntigravitySelectionActionDelegate(it) {
                        pasteFromSystemClipboard()
                    }
                }
                val promptDelegate = createPromptDelegate(viewContext) { intent, cb ->
                    currentOnLaunchFilePicker(intent, cb)
                }
                val permissionDelegate = createPermissionDelegate(
                    context = viewContext,
                    notificationsEnabledProvider = { currentNotificationsEnabled },
                    onRequestAndroidPermissions = { perms, cb ->
                        currentOnRequestAndroidPermissions(perms, cb)
                    }
                )

                session.promptDelegate = promptDelegate
                session.permissionDelegate = permissionDelegate
                if (selectionActionDelegate != null) {
                    session.selectionActionDelegate = selectionActionDelegate
                }

                session.progressDelegate = object : GeckoSession.ProgressDelegate {
                    override fun onPageStart(session: GeckoSession, url: String) {
                        if (holder.popupSession == null) {
                            currentOnUrlChange(url)
                            currentOnProgressChange(15)
                        }
                    }

                    override fun onProgressChange(session: GeckoSession, progress: Int) {
                        if (holder.popupSession == null) {
                            currentOnProgressChange(progress)
                        }
                    }

                    override fun onPageStop(session: GeckoSession, success: Boolean) {
                        if (holder.popupSession == null) {
                            currentOnProgressChange(100)
                        }
                        pushConfigToPorts()
                    }
                }

                session.contentDelegate = object : GeckoSession.ContentDelegate {
                    override fun onTitleChange(session: GeckoSession, title: String?) {
                        if (holder.popupSession == null && !title.isNullOrEmpty()) {
                            currentOnTitleChange(title)
                        }
                    }

                    override fun onCrash(session: GeckoSession) {
                        Toast.makeText(
                            viewContext,
                            "Browser engine restarted after a crash.",
                            Toast.LENGTH_LONG
                        ).show()
                        currentOnRendererCrashed()
                    }

                    override fun onKill(session: GeckoSession) {
                        currentOnRendererCrashed()
                    }

                    override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                        handleExternalDownload(viewContext, response)
                    }
                }

                session.navigationDelegate = object : GeckoSession.NavigationDelegate {
                    override fun onLocationChange(
                        session: GeckoSession,
                        url: String?,
                        perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>,
                        hasUserGesture: Boolean
                    ) {
                        if (holder.popupSession == null && !url.isNullOrEmpty()) {
                            currentOnUrlChange(url)
                        }
                    }

                    override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                        canGoBackState = canGoBack
                    }

                    override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) {
                        canGoForwardState = canGoForward
                    }

                    override fun onLoadRequest(
                        session: GeckoSession,
                        request: GeckoSession.NavigationDelegate.LoadRequest
                    ): GeckoResult<AllowOrDeny> {
                        if (!isSupportedNavigationScheme(request.uri)) {
                            handleNonHttpUri(viewContext, session, request.uri)
                            return GeckoResult.fromValue(AllowOrDeny.DENY)
                        }
                        return GeckoResult.fromValue(AllowOrDeny.ALLOW)
                    }

                    override fun onLoadError(
                        session: GeckoSession,
                        uri: String?,
                        error: org.mozilla.geckoview.WebRequestError
                    ): GeckoResult<String>? {
                        Toast.makeText(
                            viewContext,
                            "Unable to load page. Try Reload.",
                            Toast.LENGTH_SHORT
                        ).show()
                        return null
                    }

                    override fun onNewSession(
                        session: GeckoSession,
                        uri: String
                    ): GeckoResult<GeckoSession> {
                        if (!isSupportedNavigationScheme(uri)) {
                            handleNonHttpUri(viewContext, session, uri)
                            return GeckoResult.fromValue(null)
                        }

                        // Close any previous popup cleanly before swapping the single GeckoView to child.
                        holder.popupSession?.let { oldPopup ->
                            if (gv.session === oldPopup) gv.releaseSession()
                            runCatching { oldPopup.close() }
                            holder.popupSession = null
                        }

                        val child = GeckoSession(createSessionSettings(accountId, currentIsDesktopMode))
                        child.promptDelegate = promptDelegate
                        child.permissionDelegate = permissionDelegate
                        if (selectionActionDelegate != null) {
                            child.selectionActionDelegate = selectionActionDelegate
                        }

                        child.progressDelegate = object : GeckoSession.ProgressDelegate {
                            override fun onPageStart(s: GeckoSession, url: String) {
                                if (holder.popupSession === child) {
                                    currentOnProgressChange(15)
                                }
                            }

                            override fun onProgressChange(s: GeckoSession, progress: Int) {
                                if (holder.popupSession === child) {
                                    currentOnProgressChange(progress)
                                }
                            }

                            override fun onPageStop(s: GeckoSession, success: Boolean) {
                                if (holder.popupSession === child) {
                                    currentOnProgressChange(100)
                                }
                            }
                        }

                        child.contentDelegate = object : GeckoSession.ContentDelegate {
                            override fun onTitleChange(s: GeckoSession, title: String?) {
                                if (holder.popupSession === child && !title.isNullOrBlank()) {
                                    popupTitle = title
                                }
                            }

                            override fun onCloseRequest(s: GeckoSession) {
                                if (holder.popupSession === child) {
                                    closePopupSession()
                                }
                            }

                            override fun onCrash(s: GeckoSession) {
                                if (holder.popupSession === child) {
                                    closePopupSession()
                                }
                            }

                            override fun onExternalResponse(s: GeckoSession, response: WebResponse) {
                                handleExternalDownload(viewContext, response)
                            }
                        }

                        child.navigationDelegate = object : GeckoSession.NavigationDelegate {
                            override fun onLocationChange(
                                s: GeckoSession,
                                url: String?,
                                perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>,
                                hasUserGesture: Boolean
                            ) {
                                if (holder.popupSession === child && !url.isNullOrBlank()) {
                                    popupUrl = url
                                }
                            }

                            override fun onCanGoBack(s: GeckoSession, canGoBack: Boolean) {
                                if (holder.popupSession === child) {
                                    popupCanGoBack = canGoBack
                                }
                            }

                            override fun onCanGoForward(s: GeckoSession, canGoForward: Boolean) {
                                if (holder.popupSession === child) {
                                    popupCanGoForward = canGoForward
                                }
                            }

                            override fun onLoadRequest(
                                s: GeckoSession,
                                request: GeckoSession.NavigationDelegate.LoadRequest
                            ): GeckoResult<AllowOrDeny> {
                                if (!isSupportedNavigationScheme(request.uri)) {
                                    handleNonHttpUri(viewContext, s, request.uri)
                                    return GeckoResult.fromValue(AllowOrDeny.DENY)
                                }
                                return GeckoResult.fromValue(AllowOrDeny.ALLOW)
                            }
                        }

                        attachExtensionBridge(child)
                        holder.popupSession = child
                        popupCanGoBack = false
                        popupCanGoForward = false
                        popupUrl = uri
                        popupTitle = uri

                        // Swap the single GeckoView surface onto child once GeckoSession opens it.
                        gv.post {
                            if (holder.popupSession === child && child.isOpen) {
                                gv.releaseSession()
                                gv.setSession(child)
                                child.setPriorityHint(GeckoSession.PRIORITY_HIGH)
                                child.setFocused(true)
                            }
                        }
                        return GeckoResult.fromValue(child)
                    }
                }

                attachExtensionBridge(session)
                session.open(runtime)
                session.setPriorityHint(GeckoSession.PRIORITY_HIGH)
                gv.setSession(session)

                onControllerReady(
                    BrowserController(
                        canGoBackProvider = { holder.popupSession != null || canGoBackState },
                        canGoForwardProvider = {
                            if (holder.popupSession != null) popupCanGoForward else canGoForwardState
                        },
                        goBackAction = {
                            val activePopup = holder.popupSession
                            if (activePopup != null) {
                                if (popupCanGoBack) activePopup.goBack() else closePopupSession()
                            } else {
                                holder.mainSession?.goBack()
                            }
                        },
                        goForwardAction = {
                            val activePopup = holder.popupSession
                            if (activePopup != null) {
                                if (popupCanGoForward) activePopup.goForward()
                            } else {
                                holder.mainSession?.goForward()
                            }
                        },
                        reloadAction = { (holder.popupSession ?: holder.mainSession)?.reload() },
                        loadHomeAction = { homeUrl ->
                            closePopupSession()
                            holder.lastRequestedUrl = homeUrl
                            holder.mainSession?.loadUri(homeUrl)
                        },
                        pasteClipboardImageAction = {
                            pasteFromSystemClipboard()
                        }
                    )
                )

                holder.lastRequestedUrl = url
                session.loadUri(url)
                gv
            },
            update = { /* Managed via state & LaunchedEffect */ }
        )
    }

    DisposableEffect(Unit) {
        onDispose {
            activePorts.toList().forEach { port ->
                runCatching { port.disconnect() }
            }
            activePorts.clear()
            holder.view?.let { gv ->
                runCatching { gv.releaseSession() }
            }
            holder.popupSession?.let { popup ->
                runCatching { popup.close() }
            }
            holder.mainSession?.let { main ->
                runCatching { main.close() }
            }
            holder.popupSession = null
            holder.mainSession = null
            holder.view = null
        }
    }
}
