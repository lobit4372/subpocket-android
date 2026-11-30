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
import org.json.JSONObject
import java.nio.charset.Charset

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private var currentDocUri: Uri? = null
    private var pendingSaveContent: String = ""
    private var fileUploadCallback: ValueCallback<Array<Uri>>? = null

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
            val fileName = queryDisplayName(uri) ?: "altyazi.ass"
            val text = readUriTextSmart(uri)
            val payload = JSONObject().apply {
                put("name", fileName)
                put("content", text)
                put("canOverwrite", true)
            }
            runOnUiThread {
                webView.evaluateJavascript(
                    "window.onAndroidFileOpened(${JSONObject.quote(payload.toString())});",
                    null
                )
            }
        }
    }

    private val saveAsLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        if (uri != null) {
            currentDocUri = uri
            val ok = writeUriText(uri, pendingSaveContent)
            val fileName = queryDisplayName(uri) ?: "altyazi.ass"
            val payload = JSONObject().apply {
                put("ok", ok)
                put("name", fileName)
            }
            runOnUiThread {
                webView.evaluateJavascript(
                    "window.onAndroidFileSaved(${JSONObject.quote(payload.toString())});",
                    null
                )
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

    inner class SubtitleBridge {
        @JavascriptInterface
        fun openFile() {
            runOnUiThread {
                openSubtitleLauncher.launch(arrayOf("*/*"))
            }
        }

        @JavascriptInterface
        fun saveOverwrite(content: String): Boolean {
            val uri = currentDocUri ?: return false
            return writeUriText(uri, content)
        }

        @JavascriptInterface
        fun saveAs(suggestedName: String, content: String) {
            pendingSaveContent = content
            runOnUiThread {
                saveAsLauncher.launch(suggestedName)
            }
        }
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

    private fun readUriTextSmart(uri: Uri): String {
        val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
        // Strip UTF-8 BOM if present
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        // Try strict UTF-8 first, fallback to Windows-1254 (Turkish ANSI)
        return try {
            val decoder = Charsets.UTF_8.newDecoder()
            decoder.decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        } catch (_: Exception) {
            String(bytes, Charset.forName("windows-1254"))
        }
    }

    private fun writeUriText(uri: Uri, content: String): Boolean {
        return try {
            contentResolver.openOutputStream(uri, "wt")?.use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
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

        window.statusBarColor = Color.parseColor("#0f1117")
        window.navigationBarColor = Color.parseColor("#0f1117")

        webView = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#0f1117"))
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
