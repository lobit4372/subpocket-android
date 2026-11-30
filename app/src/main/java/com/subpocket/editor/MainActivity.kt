package com.subpocket.editor

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.webkit.WebViewAssetLoader
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.Charset

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private var currentDocUri: Uri? = null
    private var fileUploadCallback: ValueCallback<Array<Uri>>? = null

    private var doc: AssDocument = SubtitleEngine.parseAss(SubtitleEngine.defaultSampleAss())
    private var fileName: String = "ornek_altyazi.ass"
    private var format: String = "ass"
    private var encoding: String = "UTF-8"
    private var dirty: Boolean = false
    private var canOverwrite: Boolean = false
    private var pendingEncoding: String = "UTF-8"

    private val undoStack = ArrayDeque<AssDocument>()
    private val redoStack = ArrayDeque<AssDocument>()

    private val openSubtitleLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: SecurityException) {
            }
            currentDocUri = uri
            val name = queryDisplayName(uri) ?: "altyazi.ass"
            val (text, detectedEnc) = readUriTextSmart(uri)
            val lower = name.lowercase()
            val fmt = when {
                lower.endsWith(".srt") -> "srt"
                lower.endsWith(".vtt") -> "vtt"
                else -> "ass"
            }
            doc = if (fmt == "ass") SubtitleEngine.parseAss(text) else SubtitleEngine.parseSrtOrVtt(text)
            fileName = name
            format = fmt
            encoding = detectedEnc
            dirty = false
            canOverwrite = true
            undoStack.clear()
            redoStack.clear()
            saveAutoBackup()
            notifyDocumentChanged("Açıldı: $fileName (${doc.events.size} satır, $encoding)")
        }
    }

    private val saveAsLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        if (uri != null) {
            currentDocUri = uri
            val outText = serializeCurrentDoc()
            val ok = writeUriText(uri, outText, pendingEncoding)
            if (ok) {
                fileName = queryDisplayName(uri) ?: fileName
                encoding = pendingEncoding
                dirty = false
                canOverwrite = true
                saveAutoBackup()
                notifyDocumentChanged("Kaydedildi: $fileName ($encoding)")
            } else {
                notifyToast("Kaydetme başarısız oldu")
            }
        }
    }

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uris = if (result.resultCode == RESULT_OK && result.data?.data != null) {
            arrayOf(result.data!!.data!!)
        } else {
            null
        }
        fileUploadCallback?.onReceiveValue(uris)
        fileUploadCallback = null
    }

    private fun pushUndo() {
        undoStack.addLast(doc.deepCopy())
        if (undoStack.size > 30) undoStack.removeFirst()
        redoStack.clear()
    }

    private fun markDirty() {
        dirty = true
        saveAutoBackup()
    }

    private fun serializeCurrentDoc(): String = when (format) {
        "srt" -> SubtitleEngine.serializeSrt(doc)
        "vtt" -> SubtitleEngine.serializeVtt(doc)
        else -> SubtitleEngine.serializeAss(doc)
    }

    private fun currentJson(): String = SubtitleEngine.toJsonString(
        doc = doc,
        fileName = fileName,
        format = format,
        encoding = encoding,
        dirty = dirty,
        canOverwrite = canOverwrite,
        canUndo = undoStack.isNotEmpty(),
        canRedo = redoStack.isNotEmpty()
    )

    private fun notifyDocumentChanged(toastMsg: String? = null) {
        val json = currentJson()
        runOnUiThread {
            webView.evaluateJavascript("window.onNativeState(${JSONObject.quote(json)});", null)
            if (toastMsg != null) {
                webView.evaluateJavascript("window.showToast && window.showToast(${JSONObject.quote(toastMsg)});", null)
            }
        }
    }

    private fun notifyToast(msg: String) {
        runOnUiThread {
            webView.evaluateJavascript("window.showToast && window.showToast(${JSONObject.quote(msg)});", null)
        }
    }

    private fun autosaveFile(): File = File(filesDir, "subpocket_autosave.json")

    private fun saveAutoBackup() {
        try {
            val obj = JSONObject().apply {
                put("fileName", fileName)
                put("format", format)
                put("encoding", encoding)
                put("assContent", SubtitleEngine.serializeAss(doc))
            }
            autosaveFile().writeText(obj.toString(), Charsets.UTF_8)
        } catch (_: Exception) {
        }
    }

    private fun restoreAutoBackup() {
        try {
            val f = autosaveFile()
            if (!f.exists()) return
            val obj = JSONObject(f.readText(Charsets.UTF_8))
            val assContent = obj.optString("assContent", "")
            if (assContent.isNotEmpty()) {
                doc = SubtitleEngine.parseAss(assContent)
                fileName = obj.optString("fileName", "otoyedek.ass")
                format = obj.optString("format", "ass")
                encoding = obj.optString("encoding", "UTF-8")
            }
        } catch (_: Exception) {
        }
    }

    private fun parseIndices(indicesJson: String): Set<Int> {
        val arr = JSONArray(indicesJson)
        val set = mutableSetOf<Int>()
        for (i in 0 until arr.length()) {
            set.add(arr.getInt(i))
        }
        return set
    }

    inner class SubtitleBridge {
        @JavascriptInterface
        fun getDocumentJson(): String = currentJson()

        @JavascriptInterface
        fun openFile() {
            runOnUiThread { openSubtitleLauncher.launch(arrayOf("*/*")) }
        }

        @JavascriptInterface
        fun saveOverwrite(enc: String): String {
            val uri = currentDocUri ?: return JSONObject().put("needSaveAs", true).toString()
            val chosenEnc = enc.ifEmpty { encoding }
            val ok = writeUriText(uri, serializeCurrentDoc(), chosenEnc)
            if (ok) {
                encoding = chosenEnc
                dirty = false
                saveAutoBackup()
            }
            return JSONObject().apply {
                put("ok", ok)
                put("needSaveAs", false)
                put("state", JSONObject(currentJson()))
            }.toString()
        }

        @JavascriptInterface
        fun saveAs(suggestedName: String, enc: String) {
            pendingEncoding = enc.ifEmpty { encoding }
            runOnUiThread { saveAsLauncher.launch(suggestedName) }
        }

        @JavascriptInterface
        fun newDocument(fmt: String): String {
            pushUndo()
            format = fmt
            fileName = "yeni_altyazi.$fmt"
            currentDocUri = null
            canOverwrite = false
            doc = if (fmt == "ass") {
                SubtitleEngine.parseAss(SubtitleEngine.defaultSampleAss())
            } else {
                SubtitleEngine.parseSrt("1\n00:00:01,000 --> 00:00:03,500\nYeni satır\n")
            }
            dirty = false
            saveAutoBackup()
            return currentJson()
        }

        @JavascriptInterface
        fun undo(): String {
            if (undoStack.isNotEmpty()) {
                redoStack.addLast(doc.deepCopy())
                doc = undoStack.removeLast()
                markDirty()
            }
            return currentJson()
        }

        @JavascriptInterface
        fun redo(): String {
            if (redoStack.isNotEmpty()) {
                undoStack.addLast(doc.deepCopy())
                doc = redoStack.removeLast()
                markDirty()
            }
            return currentJson()
        }

        @JavascriptInterface
        fun addEvent(afterIdx: Int): String {
            pushUndo()
            val prev = doc.events.getOrNull(afterIdx)
            val startMs = if (prev != null) prev.endMs + 100L else 0L
            val endMs = startMs + 2500L
            val insertPos = (afterIdx + 1).coerceIn(0, doc.events.size)
            doc.events.add(
                insertPos,
                SubtitleEvent(
                    startMs = startMs,
                    endMs = endMs,
                    style = doc.styles.firstOrNull()?.fields?.get("Name") ?: "Default",
                    text = "Yeni satır"
                )
            )
            markDirty()
            return JSONObject().put("newIdx", insertPos).put("state", JSONObject(currentJson())).toString()
        }

        @JavascriptInterface
        fun updateEvent(idx: Int, jsonStr: String, recordUndo: Boolean): String {
            if (idx !in doc.events.indices) return currentJson()
            if (recordUndo) pushUndo()
            val obj = JSONObject(jsonStr)
            val ev = doc.events[idx]
            if (obj.has("startStr")) ev.startMs = SubtitleEngine.parseAssTime(obj.getString("startStr"))
            if (obj.has("endStr")) ev.endMs = SubtitleEngine.parseAssTime(obj.getString("endStr"))
            if (obj.has("startMs")) ev.startMs = obj.getLong("startMs").coerceAtLeast(0L)
            if (obj.has("endMs")) ev.endMs = obj.getLong("endMs").coerceAtLeast(0L)
            if (obj.has("style")) ev.style = obj.getString("style")
            if (obj.has("name")) ev.name = obj.getString("name")
            if (obj.has("comment")) ev.comment = obj.getBoolean("comment")
            if (obj.has("text")) ev.text = obj.getString("text")
            if (obj.has("layer")) ev.layer = obj.getString("layer")
            if (obj.has("effect")) ev.effect = obj.getString("effect")
            markDirty()
            return currentJson()
        }

        @JavascriptInterface
        fun duplicateEvent(idx: Int): String {
            if (idx !in doc.events.indices) return currentJson()
            pushUndo()
            doc.events.add(idx + 1, doc.events[idx].copyEvent())
            markDirty()
            return JSONObject().put("newIdx", idx + 1).put("state", JSONObject(currentJson())).toString()
        }

        @JavascriptInterface
        fun splitEvent(idx: Int): String {
            pushUndo()
            SubtitleEngine.splitEvent(doc, idx)
            markDirty()
            return currentJson()
        }

        @JavascriptInterface
        fun mergeWithNext(idx: Int): String {
            pushUndo()
            SubtitleEngine.mergeWithNext(doc, idx)
            markDirty()
            return currentJson()
        }

        @JavascriptInterface
        fun batchDelete(indicesJson: String): String {
            val indices = parseIndices(indicesJson)
            if (indices.size >= doc.events.size) return currentJson()
            pushUndo()
            SubtitleEngine.batchDelete(doc, indices)
            markDirty()
            return currentJson()
        }

        @JavascriptInterface
        fun batchSetStyle(indicesJson: String, styleName: String): String {
            pushUndo()
            SubtitleEngine.batchSetStyle(doc, parseIndices(indicesJson), styleName)
            markDirty()
            return currentJson()
        }

        @JavascriptInterface
        fun batchSetComment(indicesJson: String, comment: Boolean): String {
            pushUndo()
            SubtitleEngine.batchSetComment(doc, parseIndices(indicesJson), comment)
            markDirty()
            return currentJson()
        }

        @JavascriptInterface
        fun getGroupsJson(mode: String): String {
            return SubtitleEngine.getGroupsJson(doc, mode)
        }

        @JavascriptInterface
        fun batchReplaceText(indicesJson: String, newPlainText: String): String {
            val indices = parseIndices(indicesJson)
            if (indices.isEmpty()) return JSONObject().put("count", 0).put("state", JSONObject(currentJson())).toString()
            pushUndo()
            val count = SubtitleEngine.batchReplacePlainText(doc, indices, newPlainText)
            if (count > 0) markDirty()
            return JSONObject().put("count", count).put("state", JSONObject(currentJson())).toString()
        }

        @JavascriptInterface
        fun mergeConsecutiveDuplicates(): String {
            pushUndo()
            val count = SubtitleEngine.mergeConsecutiveDuplicates(doc)
            if (count > 0) markDirty()
            return JSONObject().put("count", count).put("state", JSONObject(currentJson())).toString()
        }

        @JavascriptInterface
        fun shiftTimes(deltaMs: Long, target: String, scope: String, selectedIdx: Int, indicesJson: String): String {
            pushUndo()
            val selectedSet = if (scope == "multi") parseIndices(indicesJson) else null
            SubtitleEngine.shiftTimes(
                doc = doc,
                deltaMs = deltaMs,
                target = target,
                fromIndex = if (scope == "from") selectedIdx else 0,
                onlyIndex = if (scope == "selected") selectedIdx else null,
                selectedIndices = selectedSet
            )
            markDirty()
            return currentJson()
        }

        @JavascriptInterface
        fun convertFps(fromFps: Double, toFps: Double): String {
            pushUndo()
            SubtitleEngine.convertFps(doc, fromFps, toFps)
            markDirty()
            return currentJson()
        }

        @JavascriptInterface
        fun sortByTime(): String {
            pushUndo()
            SubtitleEngine.sortEventsByTime(doc)
            markDirty()
            return currentJson()
        }

        @JavascriptInterface
        fun fixOverlaps(): String {
            pushUndo()
            val fixed = SubtitleEngine.fixOverlaps(doc)
            markDirty()
            return JSONObject().put("count", fixed).put("state", JSONObject(currentJson())).toString()
        }

        @JavascriptInterface
        fun fixTurkish(): String {
            pushUndo()
            val count = SubtitleEngine.fixTurkishMojibake(doc)
            markDirty()
            return JSONObject().put("count", count).put("state", JSONObject(currentJson())).toString()
        }

        @JavascriptInterface
        fun cleanSpaces(): String {
            pushUndo()
            val count = SubtitleEngine.cleanSpaces(doc)
            markDirty()
            return JSONObject().put("count", count).put("state", JSONObject(currentJson())).toString()
        }

        @JavascriptInterface
        fun findReplace(find: String, replace: String, isRegex: Boolean, caseSensitive: Boolean): String {
            pushUndo()
            val count = SubtitleEngine.findAndReplace(doc, find, replace, isRegex, caseSensitive)
            if (count > 0) markDirty()
            return JSONObject().put("count", count).put("state", JSONObject(currentJson())).toString()
        }

        @JavascriptInterface
        fun addStyle(): String {
            pushUndo()
            val name = "Stil_${doc.styles.size + 1}"
            doc.styles.add(SubtitleEngine.defaultStyle(name))
            markDirty()
            return JSONObject().put("newIdx", doc.styles.lastIndex).put("state", JSONObject(currentJson())).toString()
        }

        @JavascriptInterface
        fun cloneStyle(idx: Int): String {
            pushUndo()
            val newIdx = SubtitleEngine.cloneStyle(doc, idx)
            markDirty()
            return JSONObject().put("newIdx", newIdx).put("state", JSONObject(currentJson())).toString()
        }

        @JavascriptInterface
        fun updateStyle(idx: Int, jsonStr: String): String {
            if (idx !in doc.styles.indices) return currentJson()
            val obj = JSONObject(jsonStr)
            val fields = doc.styles[idx].fields
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                fields[k] = obj.getString(k)
            }
            markDirty()
            return currentJson()
        }

        @JavascriptInterface
        fun deleteStyle(idx: Int): String {
            if (doc.styles.size <= 1 || idx !in doc.styles.indices) return currentJson()
            pushUndo()
            doc.styles.removeAt(idx)
            markDirty()
            return currentJson()
        }

        @JavascriptInterface
        fun convertFormat(targetFmt: String): String {
            pushUndo()
            format = targetFmt
            fileName = fileName.replace(Regex("""\.[^.]+$"""), "") + "." + targetFmt
            markDirty()
            return currentJson()
        }

        @JavascriptInterface
        fun setEncoding(enc: String): String {
            encoding = enc
            markDirty()
            return currentJson()
        }

        @JavascriptInterface
        fun getRawPreview(): String = serializeCurrentDoc()
    }

    private fun queryDisplayName(uri: Uri): String? {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return c.getString(idx)
            }
        }
        return uri.lastPathSegment
    }

    private fun readUriTextSmart(uri: Uri): Pair<String, String> {
        val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8) to "UTF-8-BOM"
        }
        return try {
            val decoder = Charsets.UTF_8.newDecoder()
            decoder.decode(java.nio.ByteBuffer.wrap(bytes)).toString() to "UTF-8"
        } catch (_: Exception) {
            String(bytes, Charset.forName("windows-1254")) to "windows-1254"
        }
    }

    private fun writeUriText(uri: Uri, content: String, enc: String): Boolean {
        return try {
            contentResolver.openOutputStream(uri, "wt")?.use { out ->
                when (enc) {
                    "UTF-8-BOM" -> {
                        out.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
                        out.write(content.toByteArray(Charsets.UTF_8))
                    }
                    "windows-1254" -> {
                        out.write(content.toByteArray(Charset.forName("windows-1254")))
                    }
                    else -> {
                        out.write(content.toByteArray(Charsets.UTF_8))
                    }
                }
                out.flush()
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        restoreAutoBackup()

        window.statusBarColor = Color.parseColor("#0b0d13")
        window.navigationBarColor = Color.parseColor("#0b0d13")

        webView = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#0b0d13"))
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = true
                allowContentAccess = true
                mediaPlaybackRequiresUserGesture = false
                cacheMode = WebSettings.LOAD_NO_CACHE
            }
        }

        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? {
                return assetLoader.shouldInterceptRequest(request.url)
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                fileUploadCallback?.onReceiveValue(null)
                fileUploadCallback = filePathCallback
                val intent = fileChooserParams?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                    type = "*/*"
                }
                fileChooserLauncher.launch(intent)
                return true
            }
        }

        webView.addJavascriptInterface(SubtitleBridge(), "AndroidBridge")
        setContentView(webView)
        webView.loadUrl("https://appassets.androidplatform.net/assets/index.html")

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                webView.evaluateJavascript("window.onAndroidBack && window.onAndroidBack();") { res ->
                    if (res != "true") {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })
    }
}
