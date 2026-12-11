package app.readaloud

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONArray
import org.json.JSONObject

/**
 * 읽어주기 웹 앱(깃허브 페이지)을 그대로 띄우고, 소리는 휴대폰 음성 엔진으로 내는 화면.
 * 웹 앱을 고치면 이 앱도 따로 다시 설치하지 않아도 바로 바뀐다.
 */
class MainActivity : Activity() {
    private lateinit var web: WebView
    private var pageReady = false
    private val pending = mutableListOf<String>()
    private var fileCallback: ValueCallback<Array<Uri>>? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#0B78B3")
        TtsEngine.init(this)

        web = WebView(this)
        setContentView(web)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
        }
        web.addJavascriptInterface(Bridge(), "AndroidTTS")
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                pageReady = true
                pending.forEach { web.evaluateJavascript(it, null) }
                pending.clear()
                syncLine()
            }
            // 앱 주소 밖의 링크는 크롬으로 열기
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val u = request?.url ?: return false
                if (u.host == HOST) return false
                try { startActivity(Intent(Intent.ACTION_VIEW, u)) } catch (_: Exception) {}
                return true
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            // "파일 열기", "사진 고르기" 버튼
            override fun onShowFileChooser(view: WebView?, cb: ValueCallback<Array<Uri>>?, params: FileChooserParams?): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = cb
                val i = params?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).setType("*/*")
                if (params?.mode == FileChooserParams.MODE_OPEN_MULTIPLE) i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                return try { startActivityForResult(i, PICK); true } catch (_: Exception) { fileCallback = null; false }
            }
        }

        TtsEngine.listener = { ev, k ->
            runOnUiThread {
                if (ev == "line") js("window.onNativeLine&&onNativeLine($k)")
                else js("window.onNativeDone&&onNativeDone()")
            }
        }

        web.loadUrl(URL)
        handleShare(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    override fun onResume() {
        super.onResume()
        syncLine()
    }

    /** 화면에 다시 들어왔을 때, 지금 읽는 문장을 웹 화면에 표시 */
    private fun syncLine() {
        if (pageReady && TtsEngine.playing) js("window.onNativeLine&&onNativeLine(${TtsEngine.index})")
    }

    private fun js(code: String) {
        if (pageReady) web.evaluateJavascript(code, null) else pending.add(code)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PICK) return
        var uris: Array<Uri>? = null
        if (resultCode == RESULT_OK && data != null) {
            val clip = data.clipData
            uris = if (clip != null) Array(clip.itemCount) { clip.getItemAt(it).uri } else data.data?.let { arrayOf(it) }
        }
        fileCallback?.onReceiveValue(uris)
        fileCallback = null
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    /** 다른 앱의 공유 버튼으로 받은 글·주소·파일·사진을 웹 화면에 넘김 */
    private fun handleShare(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val type = intent.type ?: ""
        val d = JSONObject()
        try {
            val stream: Uri? = if (Build.VERSION.SDK_INT >= 33)
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            if (stream != null) {
                val bytes = contentResolver.openInputStream(stream)?.use { it.readBytes() } ?: ByteArray(0)
                if (type.startsWith("image/")) {
                    d.put("image", "data:$type;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP))
                } else {
                    d.put("fileText", String(bytes, Charsets.UTF_8))
                }
            }
            intent.getStringExtra(Intent.EXTRA_TEXT)?.let { d.put("text", it) }
            intent.getStringExtra(Intent.EXTRA_SUBJECT)?.let { d.put("title", it) }
        } catch (_: Exception) {}
        if (d.length() > 0) js("window.takeNative&&takeNative($d)")
        intent.action = null // 화면을 다시 열 때 또 처리하지 않게
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
        }
    }

    /** 웹 화면(자바스크립트)에서 부르는 기능: window.AndroidTTS */
    inner class Bridge {
        @JavascriptInterface
        fun speak(textsJson: String, rate: Double, pitch: Double, voice: String) {
            val arr = JSONArray(textsJson)
            val texts = List(arr.length()) { arr.getString(it) }
            runOnUiThread {
                askNotificationPermission()
                TtsService.start(this@MainActivity, texts, rate.toFloat(), pitch.toFloat(), voice)
            }
        }

        @JavascriptInterface
        fun stop() {
            TtsEngine.stop()
        }

        @JavascriptInterface
        fun voices(): String = TtsEngine.voicesJson()

        /** 방금 복사한 글(링크 탭을 누르면 주소 칸에 넣어 줌) */
        @JavascriptInterface
        fun clipboard(): String = try {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString() ?: ""
        } catch (_: Exception) { "" }
    }

    companion object {
        private const val HOST = "jettyblack0.github.io"
        private const val URL = "https://jettyblack0.github.io/tts-reader/"
        private const val PICK = 1
    }
}
