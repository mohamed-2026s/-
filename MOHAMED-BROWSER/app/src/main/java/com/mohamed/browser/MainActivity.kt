package com.mohamed.browser

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Message
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.URLEncoder

class MainActivity : AppCompatActivity() {

    private data class BrowserTab(
        val web: WebView,
        var title: String = "تبويب",
        var url: String = HOME,
        val isIncognito: Boolean = false,
        var textZoom: Int = 100,
        // Video-only candidates; images, documents and audio are deliberately excluded.
        val caughtMedia: LinkedHashSet<String> = linkedSetOf(),
        val videoHeights: LinkedHashMap<String, Int> = linkedMapOf()
    )

    private val tabs = mutableListOf<BrowserTab>()
    private var active = 0

    private lateinit var root: LinearLayout
    private lateinit var toolbar: LinearLayout
    private lateinit var tabStrip: HorizontalScrollView
    private lateinit var tabRow: LinearLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var address: EditText
    private lateinit var webHolder: FrameLayout
    private lateinit var bottom: LinearLayout
    private lateinit var floatingDownloadButton: TextView

    private var dark = true
    private var adBlock = true
    private var desktopMode = false
    private var readerMode = false
    private val prefs by lazy { getSharedPreferences("browser_data", MODE_PRIVATE) }

    companion object {
        private const val HOME = "https://www.google.com"
        private val blockedHosts = setOf(
            "doubleclick.net", "googlesyndication.com", "googleadservices.com",
            "adservice.google.com", "adnxs.com", "adsystem.com", "popads.net",
            "popcash.net", "taboola.com", "outbrain.com", "scorecardresearch.com"
        )
        private val mediaExtensions = listOf(
            ".mp4", ".webm", ".mkv", ".mov", ".m3u8", ".mp3", ".m4a", ".aac",
            ".pdf", ".zip", ".rar", ".7z", ".apk", ".jpg", ".jpeg", ".png", ".webp"
        )
        private val quickExtractors = emptyList<Pair<String, String>>()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dark = prefs.getBoolean("dark", true)
        adBlock = prefs.getBoolean("adblock", true)
        desktopMode = prefs.getBoolean("desktop_mode", false)

        buildUi()
        setupBackHandler()
        addHomeTab(incognito = false)
    }

    private fun setupBackHandler() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val web = current()?.web
                if (web?.canGoBack() == true) {
                    web.goBack()
                } else if (tabs.size > 1) {
                    closeTab(active)
                } else {
                    finish()
                }
            }
        })
    }

    private fun dp(v: Float): Int = (v * resources.displayMetrics.density).toInt()
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun fg(): Int = if (dark) Color.WHITE else Color.rgb(25, 25, 28)
    private fun bg(): Int = if (dark) Color.rgb(15, 17, 22) else Color.rgb(241, 243, 247)
    private fun panel(): Int = if (dark) Color.rgb(28, 31, 39) else Color.WHITE
    private fun accent(): Int = Color.rgb(124, 92, 255)

    private fun sharpBox(color: Int, radiusDp: Int = 8): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
        }

    private fun actionButton(label: String, size: Float = 18f, action: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = size
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setTextColor(fg())
            setTypeface(null, Typeface.BOLD)
            setOnClickListener { action() }
        }
    }

    private fun buildUi() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg())
        }

        toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), 0)
            setBackgroundColor(bg())
        }

        val addressRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = sharpBox(panel(), 16)
            setPadding(dp(4), 0, dp(2), 0)
        }

        address = EditText(this).apply {
            isSingleLine = true
            maxLines = 1
            textSize = 14f
            setTextColor(fg())
            setHintTextColor(Color.GRAY)
            hint = "ابحث أو اكتب الرابط..."
            setPadding(dp(8), 0, dp(6), 0)
            imeOptions = EditorInfo.IME_ACTION_GO
            setBackgroundColor(Color.TRANSPARENT)
            setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_GO || action == EditorInfo.IME_ACTION_DONE) {
                    navigate(text.toString())
                    true
                } else {
                    false
                }
            }
        }

        addressRow.addView(address, LinearLayout.LayoutParams(0, dp(40), 1f))
        addressRow.addView(actionButton("↻", 17f) { current()?.web?.reload() })
        addressRow.addView(actionButton("＋", 19f) { addHomeTab(incognito = false) })
        addressRow.addView(actionButton("▢", 17f) { showTabs() })
        toolbar.addView(addressRow)

        tabStrip = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        tabRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        tabStrip.addView(tabRow)
        toolbar.addView(
            tabStrip,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) }
        )

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
            progressDrawable?.setTint(accent())
        }
        toolbar.addView(
            progressBar,
            LinearLayout.LayoutParams(-1, dp(2.5f)).apply { topMargin = dp(1) }
        )

        root.addView(toolbar)

        webHolder = FrameLayout(this).apply { setBackgroundColor(Color.WHITE) }
        root.addView(webHolder, LinearLayout.LayoutParams(-1, 0, 1f))

        // Floating download shortcut, displayed above the web page.
        floatingDownloadButton = TextView(this).apply {
            text = "⬇"
            textSize = 25f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(accent())
                setStroke(dp(2), Color.WHITE)
            }
            elevation = dp(8).toFloat()
            contentDescription = "عرض الفيديوهات وجودات التحميل"
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            setOnClickListener {
                val web = current()?.web
                if (web != null) scanPageVideos(web) { showCaughtMediaDialog() }
                else showCaughtMediaDialog()
            }
            setOnLongClickListener {
                showCaughtMediaDialog()
                true
            }
        }
        webHolder.addView(
            floatingDownloadButton,
            FrameLayout.LayoutParams(dp(56), dp(56), Gravity.BOTTOM or Gravity.END).apply {
                setMargins(0, 0, dp(16), dp(16))
            }
        )

        bottom = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            setBackgroundColor(panel())
            setPadding(0, dp(2), 0, dp(2))
        }

        listOf("‹", "›", "⌂", "★", "↓", "⋮").forEachIndexed { index, label ->
            bottom.addView(
                actionButton(label, 18.5f) {
                    when (index) {
                        0 -> if (current()?.web?.canGoBack() == true) current()?.web?.goBack()
                        1 -> if (current()?.web?.canGoForward() == true) current()?.web?.goForward()
                        2 -> openHome()
                        3 -> showBookmarksDialog()
                        4 -> openIntegratedDownloadSheet()
                        5 -> showMenu()
                    }
                },
                LinearLayout.LayoutParams(0, dp(46), 1f)
            )
        }

        root.addView(bottom)
        setContentView(root)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(incognito: Boolean): WebView {
        return WebView(this).apply {
            setBackgroundColor(Color.WHITE)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = !incognito
            settings.loadsImagesAutomatically = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.setSupportZoom(true)
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.textZoom = 100
            if (desktopMode) {
                settings.userAgentString = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
            }
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(true)
            settings.allowFileAccess = false
            settings.allowContentAccess = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW

            if (incognito) {
                settings.cacheMode = WebSettings.LOAD_NO_CACHE
            }

            var lastTouchX = 0f
            var lastTouchY = 0f
            setOnTouchListener { _, event ->
                if (event.action == MotionEvent.ACTION_DOWN || event.action == MotionEvent.ACTION_MOVE) {
                    lastTouchX = event.x
                    lastTouchY = event.y
                }
                false
            }

            setOnLongClickListener { view ->
                val targetWeb = view as? WebView ?: return@setOnLongClickListener true
                val hit = targetWeb.hitTestResult
                if (handleLongPressHit(hit)) {
                    true
                } else {
                    val density = resources.displayMetrics.density
                    val x = (lastTouchX / density).toInt()
                    val y = (lastTouchY / density).toInt()
                    val script = """
                        (function() {
                          var el = document.elementFromPoint($x, $y);
                          if (!el) return JSON.stringify({});
                          var a = el.closest ? el.closest('a[href]') : null;
                          var img = el.closest ? el.closest('img') : null;
                          var video = el.closest ? el.closest('video') : null;
                          var source = video ? (video.currentSrc || video.src ||
                            (video.querySelector('source') ? video.querySelector('source').src : '')) : '';
                          return JSON.stringify({
                            link: a ? a.href : '',
                            image: img ? (img.currentSrc || img.src) : '',
                            video: source
                          });
                        })();
                    """.trimIndent()
                    targetWeb.evaluateJavascript(script) { result ->
                        val payload = try {
                            org.json.JSONTokener(result ?: "\"{}\"").nextValue() as? String
                        } catch (_: Exception) { null }
                        val data = try {
                            if (payload.isNullOrBlank()) org.json.JSONObject()
                            else org.json.JSONObject(payload)
                        } catch (_: Exception) { org.json.JSONObject() }

                        val videoUrl = data.optString("video")
                        val imageUrl = data.optString("image")
                        val linkUrl = data.optString("link")
                        runOnUiThread {
                            when {
                                videoUrl.startsWith("http") ->
                                    showMediaLongPressMenu(videoUrl, isVideo = true)
                                imageUrl.startsWith("http") ->
                                    showImageLongPressMenu(imageUrl)
                                linkUrl.startsWith("http") ->
                                    showLinkOrImageMenu(linkUrl, isImage = false)
                                else ->
                                    showLinkOrImageMenu(targetWeb.url.orEmpty(), isImage = false)
                            }
                        }
                    }
                    true
                }
            }

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val uri = request.url
                    val scheme = uri.scheme?.lowercase()
                    if (scheme == "http" || scheme == "https") return false
                    return try {
                        startActivity(Intent(Intent.ACTION_VIEW, uri))
                        true
                    } catch (_: Exception) {
                        true
                    }
                }

                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                    val fullUrl = request.url.toString()
                    val host = request.url.host?.lowercase().orEmpty()

                    if (adBlock && isAdHost(host)) {
                        return WebResourceResponse(
                            "text/plain",
                            "utf-8",
                            204,
                            "No Content",
                            emptyMap(),
                            ByteArrayInputStream(ByteArray(0))
                        )
                    }

                    // Ignore byte-range/chunk requests; they are not separate downloadable videos.
                    val hasRange = request.requestHeaders.keys.any { it.equals("Range", true) }
                    if (isVideoUrl(fullUrl) && !hasRange) {
                        runOnUiThread {
                            val tab = tabs.firstOrNull { it.web === view }
                            if (tab != null) {
                                addVideoCandidate(tab, fullUrl)
                                if (tabs.indexOf(tab) == active) updateFloatingDownloadButton()
                            }
                        }
                    }

                    return super.shouldInterceptRequest(view, request)
                }

                override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                    val tab = tabs.firstOrNull { it.web === view } ?: return
                    if (!url.isNullOrBlank()) {
                        if (tab.url != url) {
                            tab.caughtMedia.clear()
                            tab.videoHeights.clear()
                            if (tabs.indexOf(tab) == active) updateFloatingDownloadButton()
                        }
                        tab.url = if (url.startsWith("https://mohamed.browser/")) "about:home" else url
                        if (tabs.indexOf(tab) == active) {
                            address.setText(if (tab.url == "about:home") "صفحة البداية" else tab.url)
                            progressBar.visibility = View.VISIBLE
                            progressBar.progress = 10
                        }
                    }
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    val tab = tabs.firstOrNull { it.web === view } ?: return
                    if (!url.isNullOrBlank() && !url.startsWith("https://mohamed.browser/")) {
                        tab.url = url
                    } else if (url?.startsWith("https://mohamed.browser/") == true) {
                        tab.url = "about:home"
                    }
                    val pageTitle = view.title?.trim()
                    if (!pageTitle.isNullOrBlank()) {
                        tab.title = pageTitle.take(45)
                    }
                    view.settings.textZoom = tab.textZoom
                    if (tabs.indexOf(tab) == active) {
                        address.setText(if (tab.url == "about:home") "صفحة البداية" else tab.url)
                        progressBar.progress = 100
                        progressBar.postDelayed({ progressBar.visibility = View.GONE }, 250)
                    }
                    if (!tab.isIncognito) {
                        addHistory(tab.title, tab.url)
                    }
                    refreshTabs()
                    scanPageVideos(view)
                }
            }

            var lastMediaScanProgress = -1
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    if (view != null && newProgress in listOf(35, 60, 85) &&
                        newProgress > lastMediaScanProgress) {
                        lastMediaScanProgress = newProgress
                        scanPageVideos(view)
                    }
                    if (newProgress < 10) lastMediaScanProgress = -1
                    if (view === current()?.web) {
                        progressBar.progress = newProgress
                        if (newProgress >= 100) {
                            progressBar.postDelayed({ progressBar.visibility = View.GONE }, 200)
                        } else if (newProgress > 0) {
                            progressBar.visibility = View.VISIBLE
                        }
                    }
                }

                override fun onCreateWindow(
                    view: WebView?,
                    isDialog: Boolean,
                    isUserGesture: Boolean,
                    resultMsg: Message?
                ): Boolean {
                    if (!isUserGesture) return false
                    val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                    val isInc = current()?.isIncognito == true
                    val newTabView = createWebView(isInc)
                    tabs.add(BrowserTab(newTabView, title = "تبويب جديد", url = "about:blank", isIncognito = isInc))
                    active = tabs.lastIndex
                    showActiveTabView()
                    refreshTabs()
                    transport.webView = newTabView
                    resultMsg.sendToTarget()
                    return true
                }

                override fun onReceivedTitle(view: WebView?, title: String?) {
                    val tab = tabs.firstOrNull { it.web === view } ?: return
                    if (!title.isNullOrBlank()) {
                        tab.title = title.trim().take(45)
                        refreshTabs()
                    }
                }
            }

            setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                download(url, userAgent, contentDisposition, mimeType)
            }
        }
    }

    private fun adjustZoom(delta: Int) {
        val tab = current() ?: return
        val nextZoom = if (delta == 0) 100 else (tab.textZoom + delta).coerceIn(50, 200)
        tab.textZoom = nextZoom
        tab.web.settings.textZoom = nextZoom
        Toast.makeText(this, "حجم الصفحة: $nextZoom%", Toast.LENGTH_SHORT).show()
    }

    private fun handleLongPressHit(hit: WebView.HitTestResult): Boolean {
        val extra = hit.extra?.trim().orEmpty()
        if (extra.isBlank()) return false

        return when (hit.type) {
            WebView.HitTestResult.IMAGE_TYPE -> {
                showImageLongPressMenu(extra)
                true
            }
            WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                showLinkOrImageMenu(url = extra, isImage = true)
                true
            }
            WebView.HitTestResult.SRC_ANCHOR_TYPE,
            WebView.HitTestResult.EMAIL_TYPE,
            WebView.HitTestResult.GEO_TYPE,
            WebView.HitTestResult.PHONE_TYPE -> {
                showLinkOrImageMenu(url = extra, isImage = false)
                true
            }
            else -> false
        }
    }

    private fun showMediaLongPressMenu(mediaUrl: String, isVideo: Boolean) {
        if (mediaUrl.isNotBlank()) {
            Toast.makeText(this, mediaUrl.take(180), Toast.LENGTH_SHORT).show()
        }
        val kind = if (isVideo) "الفيديو" else "الوسائط"
        val options = arrayOf(
            "فتح $kind في تبويب جديد",
            "فتح في تبويب متخفٍ",
            "معاينة الرابط",
            "نسخ رابط $kind",
            "تنزيل $kind",
            "مشاركة الرابط"
        )
        AlertDialog.Builder(this)
            .setTitle("خيارات $kind")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> addTab(mediaUrl, incognito = false)
                    1 -> addTab(mediaUrl, incognito = true)
                    2 -> showPreviewDialog(mediaUrl)
                    3 -> copyToClipboard(mediaUrl)
                    4 -> confirmMediaDownload(mediaUrl, if (isVideo) "video/*" else "")
                    5 -> shareText(mediaUrl)
                }
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun confirmMediaDownload(url: String, mime: String) {
        val lower = url.substringBefore('?').lowercase()
        if (lower.endsWith(".m3u8") || lower.endsWith(".mpd") || lower.startsWith("blob:")) {
            AlertDialog.Builder(this)
                .setTitle("نوع فيديو غير مدعوم للتنزيل المباشر")
                .setMessage("هذا رابط بث أو رابط مؤقت، وليس ملف فيديو مباشرًا. MOHAMED يستطيع تنزيل ملفات الفيديو المباشرة التي يتيحها الموقع، لكنه لا يفك تشفير البث المحمي.")
                .setPositiveButton("حسنًا", null)
                .show()
            return
        }
        val name = URLUtil.guessFileName(url, null, mime)
            .ifBlank { "MOHAMED_MEDIA_${System.currentTimeMillis()}" }
        AlertDialog.Builder(this)
            .setTitle("تأكيد تنزيل الوسائط")
            .setMessage("اسم الملف: $name\nسيتم حفظه في مجلد Download.")
            .setPositiveButton("تنزيل") { _, _ ->
                startDownloadRequest(url, name, current()?.web?.settings?.userAgentString.orEmpty(), mime)
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showLinkOrImageMenu(url: String, isImage: Boolean) {
        if (url.isNotBlank()) {
            Toast.makeText(this, url.take(180), Toast.LENGTH_SHORT).show()
        }
        val headerTitle = if (isImage) "خيارات الصورة والرابط" else "خيارات المنشور والرابط"
        val options = if (isImage) {
            arrayOf(
                "الفتح في علامة تبويب جديدة",
                "فتح في علامة تبويب تصفّح متخفي",
                "معاينة الرابط داخل نافذة",
                "نسخ عنوان الرابط",
                "تنزيل الرابط / الصورة",
                "مشاركة الرابط",
                "فتح الصورة في تبويب جديد",
                "تنزيل الصورة"
            )
        } else {
            arrayOf(
                "الفتح في علامة تبويب جديدة",
                "فتح في علامة تبويب تصفّح متخفي",
                "معاينة الرابط داخل نافذة",
                "نسخ عنوان الرابط",
                "تنزيل الرابط",
                "مشاركة الرابط"
            )
        }

        AlertDialog.Builder(this)
            .setTitle(headerTitle)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> addTab(url, incognito = false)
                    1 -> addTab(url, incognito = true)
                    2 -> showPreviewDialog(url)
                    3 -> copyToClipboard(url)
                    4 -> {
                        confirmMediaDownload(url, "")
                    }
                    5 -> shareText(url)
                    6 -> addTab(url, incognito = false)
                    7 -> {
                        confirmMediaDownload(url, "image/*")
                    }
                }
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun showImageLongPressMenu(imageUrl: String) {
        if (imageUrl.isNotBlank()) {
            Toast.makeText(this, imageUrl.take(180), Toast.LENGTH_SHORT).show()
        }
        val options = arrayOf(
            "فتح الصورة في علامة تبويب جديدة",
            "فتح في تبويب تصفّح متخفي",
            "معاينة الصورة",
            "نسخ رابط الصورة",
            "تنزيل الصورة",
            "مشاركة رابط الصورة"
        )
        AlertDialog.Builder(this)
            .setTitle("خيارات الصورة")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> addTab(imageUrl, incognito = false)
                    1 -> addTab(imageUrl, incognito = true)
                    2 -> showPreviewDialog(imageUrl)
                    3 -> copyToClipboard(imageUrl)
                    4 -> {
                        confirmMediaDownload(imageUrl, "image/*")
                    }
                    5 -> shareText(imageUrl)
                }
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun showPreviewDialog(previewUrl: String) {
        val previewWeb = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadsImagesAutomatically = true
            webViewClient = WebViewClient()
            loadUrl(previewUrl)
        }

        AlertDialog.Builder(this)
            .setTitle("معاينة سريعة")
            .setView(previewWeb)
            .setPositiveButton("فتح في تبويب") { _, _ -> addTab(previewUrl, incognito = false) }
            .setNeutralButton("تنزيل") { _, _ ->
                val fileName = URLUtil.guessFileName(previewUrl, null, null)
                    .ifBlank { "MOHAMED_${System.currentTimeMillis()}" }
                startDownloadRequest(previewUrl, fileName, previewWeb.settings.userAgentString, "")
            }
            .setNegativeButton("إغلاق") { dialog, _ ->
                previewWeb.stopLoading()
                previewWeb.destroy()
                dialog.dismiss()
            }
            .setOnDismissListener {
                previewWeb.stopLoading()
                previewWeb.destroy()
            }
            .show()
    }

    // Accept only a real video file path or one manifest URL. Never match an extension
    // appearing in an arbitrary query string (a common source of dozens of false results).
    private fun isVideoUrl(url: String): Boolean {
        val uri = try { Uri.parse(url) } catch (_: Exception) { return false }
        if (!uri.scheme.equals("http", true) && !uri.scheme.equals("https", true)) return false
        val path = (uri.path ?: "").lowercase()
        return path.endsWith(".mp4") || path.endsWith(".webm") || path.endsWith(".m4v") ||
            path.endsWith(".mov") || path.endsWith(".m3u8") || path.endsWith(".mpd")
    }

    private fun isDirectVideoFile(url: String): Boolean {
        val path = try { Uri.parse(url).path.orEmpty().lowercase() } catch (_: Exception) { return false }
        return path.endsWith(".mp4") || path.endsWith(".webm") || path.endsWith(".m4v") || path.endsWith(".mov")
    }

    // Keep quality/format identifiers (for example itag=18/22 or quality=720),
    // but ignore expiring signatures so repeated scans do not create duplicates.
    private fun videoIdentity(url: String): String = try {
        val u = Uri.parse(url)
        val meaningful = setOf(
            "itag", "quality", "resolution", "height", "format", "f", "type",
            "mime", "media", "variant", "video_codec", "audio"
        )
        val query = u.queryParameterNames
            .filter { it.lowercase() in meaningful }
            .sorted()
            .joinToString("&") { key ->
                "${key.lowercase()}=${u.getQueryParameter(key).orEmpty().lowercase()}"
            }
        (u.host.orEmpty() + u.path.orEmpty()).lowercase() +
            if (query.isNotBlank()) "?$query" else ""
    } catch (_: Exception) { url.substringBefore('&').lowercase() }

    private fun addVideoCandidate(tab: BrowserTab, url: String, height: Int = 0) {
        if (!isVideoUrl(url)) return
        val identity = videoIdentity(url)
        val existing = tab.caughtMedia.firstOrNull { videoIdentity(it) == identity }
        if (existing == null && tab.caughtMedia.size < 8) tab.caughtMedia.add(url)
        val stored = existing ?: url
        if (height > 0) tab.videoHeights[stored] = height
    }

    private fun updateFloatingDownloadButton() {
        if (!::floatingDownloadButton.isInitialized) return
        val count = current()?.caughtMedia?.size ?: 0
        floatingDownloadButton.visibility = if (count > 0) View.VISIBLE else View.GONE
        floatingDownloadButton.contentDescription = if (count > 0)
            "الفيديوهات المكتشفة: $count" else "لا توجد فيديوهات مكتشفة"
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun scanPageVideos(web: WebView, onComplete: (() -> Unit)? = null) {
        val script = """
            (function() {
              var out = [];
              var seen = {};
              function add(u, h) {
                if (!u || !/^https?:/i.test(u) || seen[u]) return;
                seen[u] = true;
                out.push({url:u, height:h || 0});
              }

              // Actual media elements and their source variants.
              document.querySelectorAll('video').forEach(function(v) {
                add(v.currentSrc, v.videoHeight || 0);
                add(v.src, v.videoHeight || 0);
                v.querySelectorAll('source').forEach(function(s) {
                  add(s.src, v.videoHeight || 0);
                });
              });

              // Some sites attach media URLs through source attributes rather than
              // keeping them on the video element.
              document.querySelectorAll('source[src], video[src]').forEach(function(el) {
                add(el.currentSrc || el.src || el.getAttribute('src'), 0);
              });

              // Capture media files already requested by this page. This often finds
              // direct MP4 variants that are not exposed as a normal <video src>.
              try {
                performance.getEntriesByType('resource').forEach(function(entry) {
                  var u = entry.name || '';
                  if (/\.(mp4|webm|m4v|mov|m3u8|mpd)(?:[?#]|$)/i.test(u)) add(u, 0);
                });
              } catch (e) {}

              return JSON.stringify(out);
            })();
        """.trimIndent()
        web.evaluateJavascript(script) { result ->
            try {
                val payload = org.json.JSONTokener(result ?: "\"[]\"").nextValue() as? String
                val array = JSONArray(payload ?: "[]")
                val tab = tabs.firstOrNull { it.web === web }
                if (tab != null) {
                    for (i in 0 until array.length()) {
                        val item = array.optJSONObject(i) ?: continue
                        val url = item.optString("url")
                        if (isVideoUrl(url)) {
                            addVideoCandidate(tab, url, item.optInt("height", 0))
                        }
                    }
                }
            } catch (_: Exception) { }
            runOnUiThread {
                if (web === current()?.web) updateFloatingDownloadButton()
                onComplete?.invoke()
            }
        }
    }

    private fun videoQualityLabel(url: String, height: Int = 0): String {
        val value = if (height > 0) height else run {
            val uri = try { Uri.parse(url) } catch (_: Exception) { null }
            val path = uri?.lastPathSegment.orEmpty().lowercase()
            val query = uri?.queryParameterNames.orEmpty().associateWith { key -> uri?.getQueryParameter(key).orEmpty() }
            val source = path + " " + query.filterKeys {
                it.lowercase() in setOf("quality", "resolution", "height", "format", "itag", "f")
            }.values.joinToString(" ")
            Regex("(?:^|[^0-9])(2160|1440|1080|720|540|480|360|240)(?:p|[^0-9]|$)")
                .find(source)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        }
        return when {
            value >= 2000 -> "${value}p · 4K"
            value >= 1400 -> "${value}p · QHD"
            value >= 1000 -> "${value}p · Full HD"
            value >= 700 -> "${value}p · HD"
            value >= 400 -> "${value}p · SD"
            value > 0 -> "${value}p"
            url.substringBefore('?').substringBefore('#').endsWith(".m3u8", true) ||
                url.substringBefore('?').substringBefore('#').endsWith(".mpd", true) -> "بث متكيف · الجودة يحددها الموقع"
            else -> "جودة غير معلومة · ملف مباشر"
        }
    }

    private fun isAdHost(host: String): Boolean {
        if (host.isBlank()) return false
        return blockedHosts.any { host == it || host.endsWith(".$it") } ||
            host.startsWith("ad.") || host.startsWith("ads.")
    }

    private fun current(): BrowserTab? = tabs.getOrNull(active)

    private fun showActiveTabView() {
        val tab = current() ?: return
        tab.web.settings.textZoom = tab.textZoom
        webHolder.removeAllViews()
        webHolder.addView(tab.web, FrameLayout.LayoutParams(-1, -1))
        address.setText(if (tab.url == "about:home") "صفحة البداية" else tab.url)
        updateFloatingDownloadButton()
    }

    private fun homePageHtml(): String = """
        <!doctype html>
        <html lang="ar" dir="rtl">
        <head>
          <meta charset="utf-8">
          <meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1">
          <title>MOHAMED BROWSER</title>
          <style>
            *{box-sizing:border-box} body{margin:0;min-height:100vh;background:radial-gradient(ellipse at 8% 8%,#4930a8 0,transparent 34%),radial-gradient(ellipse at 92% 28%,#075985 0,transparent 32%),radial-gradient(ellipse at 55% 100%,#7c2d72 0,transparent 35%),linear-gradient(145deg,#10152d,#101827 58%,#091323);color:#f8fafc;font-family:Arial,Tahoma,sans-serif;padding:28px 18px 36px}
            .wrap{max-width:720px;margin:0 auto}.brand{font-size:13px;letter-spacing:3px;color:#c4b5fd;font-weight:900;text-align:center;margin-top:7vh;text-shadow:0 0 22px #a78bfa88}
            h1{text-align:center;font-size:30px;margin:14px 0 9px;text-shadow:0 4px 24px #0008}.sub{text-align:center;color:#cbd5e1;font-size:14px;margin:0 0 28px}
            form{display:flex;gap:8px;background:#fff;padding:7px;border-radius:20px;box-shadow:0 16px 42px #02061788,0 0 0 2px #ffffff30}
            input{flex:1;min-width:0;border:0;outline:0;padding:12px 10px;font-size:16px;color:#172033;background:transparent}
            button{border:0;border-radius:15px;background:linear-gradient(135deg,#8b5cf6,#3b82f6 55%,#06b6d4);color:white;padding:0 19px;font-weight:800;font-size:15px;box-shadow:0 6px 18px #3b82f655}
            .section{font-size:13px;color:#e2e8f0;margin:30px 2px 13px;font-weight:700}.grid{display:grid;grid-template-columns:repeat(4,1fr);gap:12px}
            a.tile{color:#f8fafc;text-decoration:none;background:linear-gradient(145deg,#ffffff20,#ffffff09);border:1px solid #ffffff28;border-radius:19px;min-height:98px;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:9px;font-size:12px;backdrop-filter:blur(14px);box-shadow:0 8px 22px #02061738;transition:transform .16s,border-color .16s}
            a.tile:active{transform:scale(.96);border-color:#c4b5fd}.ico{width:40px;height:40px;border-radius:14px;background:linear-gradient(135deg,#ffffff32,#ffffff12);display:grid;place-items:center;font-size:21px;box-shadow:inset 0 1px #ffffff38}
            a.tile:nth-child(4n+1) .ico{background:linear-gradient(135deg,#7c3aed,#4f46e5)}a.tile:nth-child(4n+2) .ico{background:linear-gradient(135deg,#ef4444,#f97316)}a.tile:nth-child(4n+3) .ico{background:linear-gradient(135deg,#0891b2,#2563eb)}a.tile:nth-child(4n) .ico{background:linear-gradient(135deg,#059669,#0d9488)}
            .foot{text-align:center;color:#a5b4c8;font-size:11px;margin-top:36px}
            @media(max-width:380px){.grid{gap:8px}a.tile{min-height:84px}.ico{width:35px;height:35px}}
          </style>
        </head>
        <body><main class="wrap">
          <div class="brand">MOHAMED BROWSER</div>
          <h1>كل الإنترنت في مكان واحد</h1>
          <p class="sub">تصفح أسرع، أدواتك المفضلة، وخصوصيتك بين يديك</p>
          <form action="https://www.google.com/search" method="get">
            <input name="q" type="search" placeholder="ابحث في الإنترنت..." autocomplete="off">
            <button type="submit">بحث</button>
          </form>
          <div class="section">مواقع سريعة</div>
          <div class="grid">
            <a class="tile" href="https://www.google.com"><span class="ico">🔎</span><span>Google</span></a>
            <a class="tile" href="https://www.youtube.com"><span class="ico">▶️</span><span>YouTube</span></a>
            <a class="tile" href="https://www.facebook.com"><span class="ico">f</span><span>Facebook</span></a>
            <a class="tile" href="https://www.tiktok.com"><span class="ico">♪</span><span>TikTok</span></a>
            <a class="tile" href="https://www.wikipedia.org"><span class="ico">🌐</span><span>Wikipedia</span></a>
            <a class="tile" href="https://mail.google.com"><span class="ico">✉️</span><span>Gmail</span></a>
            <a class="tile" href="https://www.bing.com"><span class="ico">ⓑ</span><span>Bing</span></a>
            <a class="tile" href="https://duckduckgo.com"><span class="ico">🦆</span><span>DuckDuckGo</span></a>
            <a class="tile" href="https://web.telegram.org"><span class="ico">✈️</span><span>Telegram</span></a>
            <a class="tile" href="https://www.instagram.com"><span class="ico">📸</span><span>Instagram</span></a>
            <a class="tile" href="https://www.google.com/maps"><span class="ico">📍</span><span>Maps</span></a>
            <a class="tile" href="https://chatgpt.com"><span class="ico">✳️</span><span>ChatGPT</span></a>
          </div>
          <div class="foot">صفحة البداية الخاصة بمتصفح MOHAMED</div>
        </main></body></html>
    """.trimIndent()

    private fun addHomeTab(incognito: Boolean) {
        val web = createWebView(incognito)
        val tab = BrowserTab(web, title = "صفحة البداية", url = "about:home", isIncognito = incognito)
        tabs.add(tab)
        active = tabs.lastIndex
        showActiveTabView()
        web.loadDataWithBaseURL("https://mohamed.browser/", homePageHtml(), "text/html", "UTF-8", null)
        refreshTabs()
    }

    private fun openHome() {
        val tab = current() ?: return
        tab.title = "صفحة البداية"
        tab.url = "about:home"
        tab.caughtMedia.clear()
        tab.videoHeights.clear()
        updateFloatingDownloadButton()
        tab.web.loadDataWithBaseURL("https://mohamed.browser/", homePageHtml(), "text/html", "UTF-8", null)
        address.setText("صفحة البداية")
        refreshTabs()
    }

    private fun addTab(url: String, incognito: Boolean = false) {
        if (url == "about:home") {
            addHomeTab(incognito)
            return
        }
        val web = createWebView(incognito)
        val tab = BrowserTab(web, title = if (incognito) "متخفي" else "تبويب", url = url, isIncognito = incognito)
        tabs.add(tab)
        active = tabs.lastIndex
        showActiveTabView()
        web.loadUrl(url)
        refreshTabs()
    }

    private fun switchTab(index: Int) {
        if (index !in tabs.indices) return
        active = index
        showActiveTabView()
        refreshTabs()
    }

    private fun closeTab(index: Int) {
        if (index !in tabs.indices) return
        if (tabs.size <= 1) {
            finish()
            return
        }
        val target = tabs.removeAt(index)
        target.web.stopLoading()
        target.web.destroy()
        active = index.coerceAtMost(tabs.lastIndex).coerceAtLeast(0)
        showActiveTabView()
        refreshTabs()
    }

    private fun refreshTabs() {
        tabRow.removeAllViews()
        tabs.forEachIndexed { i, tab ->
            val chipBg = when {
                i == active && tab.isIncognito -> Color.rgb(55, 45, 85)
                tab.isIncognito -> Color.rgb(34, 28, 52)
                i == active -> panel()
                else -> bg()
            }
            val chip = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = sharpBox(chipBg, 6)
                setPadding(dp(7), dp(2), dp(4), dp(2))
            }
            val labelText = if (tab.isIncognito) "🕵️ ${tab.title.ifBlank { "متخفي" }}" else tab.title.ifBlank { "تبويب" }
            chip.addView(
                TextView(this).apply {
                    text = labelText.take(15)
                    setTextColor(fg())
                    textSize = 12f
                    setOnClickListener { switchTab(i) }
                }
            )
            chip.addView(
                TextView(this).apply {
                    text = " ×"
                    setTextColor(fg())
                    textSize = 13f
                    setPadding(dp(2), 0, dp(2), 0)
                    setOnClickListener { closeTab(i) }
                }
            )
            tabRow.addView(
                chip,
                LinearLayout.LayoutParams(-2, dp(26)).apply {
                    setMargins(dp(2), dp(1), dp(2), dp(1))
                }
            )
        }
    }

    private fun navigate(raw: String) {
        val value = raw.trim()
        if (value.isEmpty()) return
        val url = when {
            value.startsWith("https://", ignoreCase = true) ||
                value.startsWith("http://", ignoreCase = true) -> value
            value.contains(".") && !value.contains(" ") -> "https://$value"
            else -> searchUrl(value)
        }
        current()?.let { tab ->
            tab.url = url
            address.setText(url)
            tab.web.loadUrl(url)
        }
    }

    private fun addHistory(title: String, url: String) {
        if (!url.startsWith("http")) return
        val arr = JSONArray(prefs.getString("history", "[]"))
        val item = JSONObject()
            .put("title", title)
            .put("url", url)
            .put("time", System.currentTimeMillis())

        val next = JSONArray().put(item)
        for (i in 0 until minOf(arr.length(), 499)) {
            val old = arr.optJSONObject(i) ?: continue
            if (old.optString("url") != url) {
                next.put(old)
            }
        }
        prefs.edit().putString("history", next.toString()).apply()
    }

    private fun saveCurrentBookmark() {
        val tab = current() ?: return
        val arr = JSONArray(prefs.getString("bookmarks", "[]"))
        for (i in 0 until arr.length()) {
            if (arr.optJSONObject(i)?.optString("url") == tab.url) {
                Toast.makeText(this, "الموقع موجود بالفعل في الإشارات المرجعية", Toast.LENGTH_SHORT).show()
                return
            }
        }
        arr.put(JSONObject().put("title", tab.title).put("url", tab.url))
        prefs.edit().putString("bookmarks", arr.toString()).apply()
        Toast.makeText(this, "تمت إضافة الموقع إلى الإشارات المرجعية", Toast.LENGTH_SHORT).show()
    }

    private fun showBookmarksDialog() {
        val arr = JSONArray(prefs.getString("bookmarks", "[]"))
        val options = mutableListOf("★ حفظ الصفحة الحالية")
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            options.add("${obj.optString("title", "موقع")} (${obj.optString("url")})")
        }

        AlertDialog.Builder(this)
            .setTitle("الإشارات المرجعية")
            .setItems(options.toTypedArray()) { _, which ->
                if (which == 0) {
                    saveCurrentBookmark()
                } else {
                    val targetUrl = arr.optJSONObject(which - 1)?.optString("url") ?: HOME
                    navigate(targetUrl)
                }
            }
            .setNeutralButton("مسح الكل") { _, _ ->
                prefs.edit().putString("bookmarks", "[]").apply()
                Toast.makeText(this, "تم مسح الإشارات المرجعية", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun openIntegratedDownloadSheet() {
        val tab = current()
        val pageUrl = tab?.url.orEmpty()
        val caught = tab?.caughtMedia?.toList().orEmpty()
        val targetUrl = caught.firstOrNull() ?: pageUrl

        val items = mutableListOf<String>()
        if (targetUrl.startsWith("http")) {
            items.add("تحميل مباشر للرابط الحالي/الملتقط")
            items.add("نسخ الرابط")
            quickExtractors.forEach { (name, _) ->
                items.add("جلب عبر أداة: $name")
            }
        }
        if (caught.isNotEmpty()) {
            items.add("الروابط الملتقطة في الصفحة (${caught.size})")
        }
        items.add("عرض التنزيلات على الجهاز")

        AlertDialog.Builder(this)
            .setTitle("التحميل المدمج")
            .setMessage(if (targetUrl.isNotBlank()) "الرابط:\n$targetUrl" else "اختر إجراء التحميل")
            .setItems(items.toTypedArray()) { _, which ->
                val hasUrl = targetUrl.startsWith("http")
                var idx = which
                if (hasUrl) {
                    when (idx) {
                        0 -> {
                            val fileName = URLUtil.guessFileName(targetUrl, null, null)
                                .ifBlank { "MOHAMED_${System.currentTimeMillis()}" }
                            startDownloadRequest(targetUrl, fileName, tab?.web?.settings?.userAgentString.orEmpty(), "")
                            return@setItems
                        }
                        1 -> {
                            copyToClipboard(targetUrl)
                            return@setItems
                        }
                        else -> {
                            idx -= 2
                            if (idx in quickExtractors.indices) {
                                openExtractor(quickExtractors[idx].second, targetUrl)
                                return@setItems
                            }
                            idx -= quickExtractors.size
                        }
                    }
                }
                if (caught.isNotEmpty()) {
                    if (idx == 0) {
                        showCaughtMediaDialog()
                        return@setItems
                    }
                    idx -= 1
                }
                if (idx == 0) {
                    showDownloads()
                }
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun openExtractor(extractorBase: String, sourceUrl: String) {
        copyToClipboard(sourceUrl)
        val finalUrl = if (extractorBase.endsWith("=")) {
            extractorBase + URLEncoder.encode(sourceUrl, "UTF-8")
        } else {
            extractorBase
        }
        addTab(finalUrl, incognito = current()?.isIncognito == true)
        Toast.makeText(this, "تم نسخ الرابط وفتح أداة التحميل", Toast.LENGTH_LONG).show()
    }

    private fun showCaughtMediaDialog() {
        val tab = current()
        val list = tab?.caughtMedia?.distinctBy { videoIdentity(it) }.orEmpty()
        if (list.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("تحميل الفيديو")
                .setMessage("لم نعثر على رابط فيديو مباشر حتى الآن. شغّل الفيديو وانتظر عدة ثوانٍ ثم أعد الفحص. أضاف المتصفح فحص عناصر الفيديو ومصادر الصفحة وطلبات الوسائط التي ظهرت أثناء التحميل. بعض المواقع تستخدم روابط blob أو بثًا مجزأً أو روابط محمية لا يمكن تحويلها إلى ملف MP4 مباشر من WebView. لن ننشئ جودات وهمية أو ننزّل أجزاء البث كأنها فيديو كامل.")
                .setPositiveButton("فحص مرة أخرى") { _, _ ->
                    current()?.web?.let { scanPageVideos(it) { showCaughtMediaDialog() } }
                }
                .setNegativeButton("إغلاق", null)
                .show()
            return
        }

        val labels = list.mapIndexed { index, url ->
            val height = tab?.videoHeights?.get(url) ?: 0
            val quality = videoQualityLabel(url, height)
            val type = if (isDirectVideoFile(url)) "ملف فيديو مباشر" else "بث متكيف — لا يُنزّل كملف MP4 مباشر"
            "${index + 1}. $quality\n$type"
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("الفيديوهات المباشرة (${list.size})")
            .setItems(labels) { _, which ->
                val url = list[which]
                if (!isDirectVideoFile(url)) {
                    AlertDialog.Builder(this)
                        .setTitle("هذا بث وليس ملف فيديو مباشرًا")
                        .setMessage("الموقع لم يعطِ المتصفح ملف MP4 مستقلًا. لن ننزّل ملفًا صغيرًا أو جزءًا ناقصًا ونسميه فيديو. إذا كان الموقع يتيح ملفات MP4 بجودات مختلفة فستظهر كخيارات منفصلة.")
                        .setPositiveButton("حسنًا", null)
                        .show()
                    return@setItems
                }
                val quality = videoQualityLabel(url, tab?.videoHeights?.get(url) ?: 0)
                val ext = try { Uri.parse(url).lastPathSegment?.substringAfterLast('.', "mp4") } catch (_: Exception) { "mp4" }
                val fileName = "MOHAMED_VIDEO_${quality.substringBefore(' ')}_${System.currentTimeMillis()}.$ext"
                AlertDialog.Builder(this)
                    .setTitle("تنزيل الفيديو")
                    .setMessage("الجودة: $quality\nسيتم استخدام ملفات تعريف الارتباط ومرجع الصفحة الحالي عند توفرهما. إذا رفض الموقع الرابط فلن يكون الملف صالحًا.")
                    .setPositiveButton("تنزيل") { _, _ ->
                        val activeTab = current()
                        startDownloadRequest(url, fileName, activeTab?.web?.settings?.userAgentString.orEmpty(), "video/*", activeTab?.url.orEmpty())
                    }
                    .setNeutralButton("نسخ الرابط") { _, _ -> copyToClipboard(url) }
                    .setNegativeButton("إلغاء", null)
                    .show()
            }
            .setPositiveButton("فحص مرة أخرى") { _, _ ->
                current()?.web?.let { scanPageVideos(it) { showCaughtMediaDialog() } }
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun copyToClipboard(text: String) {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("link", text))
        Toast.makeText(this, "تم نسخ الرابط", Toast.LENGTH_SHORT).show()
    }

    private fun shareText(text: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        startActivity(Intent.createChooser(intent, "مشاركة"))
    }

    private fun download(url: String, userAgent: String, disposition: String, mime: String) {
        if (url.startsWith("blob:", ignoreCase = true) || url.startsWith("data:", ignoreCase = true)) {
            Toast.makeText(
                this,
                "هذا النوع من الروابط المؤقتة لا يدعم التحميل المباشر من المتصفح",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        val rawName = URLUtil.guessFileName(url, disposition, mime)
        val fileName = rawName.ifBlank { "MOHAMED_BROWSER_${System.currentTimeMillis()}" }

        AlertDialog.Builder(this)
            .setTitle("تأكيد التحميل")
            .setMessage("اسم الملف: $fileName")
            .setPositiveButton("تحميل") { _, _ ->
                startDownloadRequest(url, fileName, userAgent, mime)
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun startDownloadRequest(url: String, fileName: String, userAgent: String, mime: String, referer: String = current()?.url.orEmpty()) {
        val parsed = try { Uri.parse(url) } catch (_: Exception) { null }
        if (parsed == null || !(parsed.scheme.equals("http", true) || parsed.scheme.equals("https", true))) {
            Toast.makeText(this, "الرابط غير صالح للتنزيل المباشر", Toast.LENGTH_LONG).show()
            return
        }
        if (url.startsWith("blob:", true) || url.startsWith("data:", true)) {
            Toast.makeText(this, "هذا رابط مؤقت لا يدعم التنزيل المباشر", Toast.LENGTH_LONG).show()
            return
        }
        try {
            val safeName = fileName.map { ch ->
                if (ch in charArrayOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')) '_' else ch
            }.joinToString("").take(180).ifBlank { "MOHAMED_DOWNLOAD" }
            val request = DownloadManager.Request(parsed)
                .setTitle(safeName)
                .setDescription("MOHAMED BROWSER")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, safeName)
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(false)

            if (mime.isNotBlank() && !mime.equals("application/octet-stream", ignoreCase = true)) {
                request.setMimeType(mime)
            }
            if (userAgent.isNotBlank()) {
                request.addRequestHeader("User-Agent", userAgent)
            }
            val cookie = CookieManager.getInstance().getCookie(url)
            if (!cookie.isNullOrBlank()) {
                request.addRequestHeader("Cookie", cookie)
            }
            if (referer.startsWith("http", true)) {
                request.addRequestHeader("Referer", referer)
                try {
                    val origin = Uri.parse(referer).let { "${it.scheme}://${it.host}" }
                    request.addRequestHeader("Origin", origin)
                } catch (_: Exception) { }
            }
            request.addRequestHeader("Accept", "video/*,application/octet-stream;q=0.9,*/*;q=0.8")

            val manager = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
            manager.enqueue(request)
            Toast.makeText(this, "بدأ التحميل — راجع إشعارات الهاتف", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "تعذر بدء التحميل: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun showTabs() {
        val labels = tabs.mapIndexed { i, t ->
            val prefix = if (t.isIncognito) "[متخفي] " else ""
            "${i + 1}. $prefix${t.title}"
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("علامات التبويب")
            .setItems(labels) { _, which -> switchTab(which) }
            .setPositiveButton("تبويب عادي") { _, _ -> addHomeTab(incognito = false) }
            .setNeutralButton("تبويب متخفي") { _, _ -> addHomeTab(incognito = true) }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun showMenu() {
        val currentZoom = current()?.textZoom ?: 100
        val items = arrayOf(
            "تكبير الصفحة (+)",
            "تصغير الصفحة (-)",
            "حجم الصفحة الافتراضي ($currentZoom%)",
            "تبويب تصفّح متخفي جديد",
            "الإشارات المرجعية",
            "حفظ الصفحة في الإشارات المرجعية",
            "التحميلات وإدارة الملفات",
            "الوسائط التي اكتشفها المتصفح",
            "سجل التصفح",
            "التنزيلات",
            "حفظ الصفحة دون إنترنت",
            "الوضع الليلي / النهاري",
            "حاجب الإعلانات: ${if (adBlock) "مفعّل" else "متوقف"}",
            "مسح سجل التصفح",
            "البحث داخل الصفحة",
            "ترجمة الصفحة إلى العربية",
            "وضع القراءة: ${if (readerMode) "إيقاف" else "تشغيل"}",
            "عرض نسخة الكمبيوتر: ${if (desktopMode) "إيقاف" else "تشغيل"}",
            "اختيار محرك البحث",
            "مشاركة الصفحة الحالية",
            "معلومات وأمان الموقع",
            "فتح الصفحة في متصفح خارجي",
            "مسح بيانات التصفح بالكامل"
        )
        AlertDialog.Builder(this)
            .setTitle("القائمة")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> adjustZoom(15)
                    1 -> adjustZoom(-15)
                    2 -> adjustZoom(0)
                    3 -> addHomeTab(incognito = true)
                    4 -> showBookmarksDialog()
                    5 -> saveCurrentBookmark()
                    6 -> openIntegratedDownloadSheet()
                    7 -> showCaughtMediaDialog()
                    8 -> showSaved("history", "سجل التصفح")
                    9 -> showDownloads()
                    10 -> savePage()
                    11 -> {
                        dark = !dark
                        prefs.edit().putBoolean("dark", dark).apply()
                        recreate()
                    }
                    12 -> {
                        adBlock = !adBlock
                        prefs.edit().putBoolean("adblock", adBlock).apply()
                        Toast.makeText(this, "تم تحديث حاجب الإعلانات", Toast.LENGTH_SHORT).show()
                    }
                    13 -> {
                        prefs.edit().putString("history", "[]").apply()
                        Toast.makeText(this, "تم مسح السجل", Toast.LENGTH_SHORT).show()
                    }
                    14 -> showFindDialog()
                    15 -> translateCurrentPage()
                    16 -> toggleReaderMode()
                    17 -> toggleDesktopMode()
                    18 -> chooseSearchEngine()
                    19 -> shareCurrentPage()
                    20 -> showSiteInfo()
                    21 -> openCurrentExternally()
                    22 -> clearBrowsingData()
                }
            }
            .show()
    }

    private fun searchUrl(query: String): String {
        val encoded = URLEncoder.encode(query, "UTF-8")
        return when (prefs.getString("search_engine", "Google")) {
            "Bing" -> "https://www.bing.com/search?q=$encoded"
            "DuckDuckGo" -> "https://duckduckgo.com/?q=$encoded"
            else -> "https://www.google.com/search?q=$encoded"
        }
    }

    private fun chooseSearchEngine() {
        val engines = arrayOf("Google", "Bing", "DuckDuckGo")
        val selected = engines.indexOf(prefs.getString("search_engine", "Google")).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("محرك البحث الافتراضي")
            .setSingleChoiceItems(engines, selected) { dialog, which ->
                prefs.edit().putString("search_engine", engines[which]).apply()
                dialog.dismiss()
                Toast.makeText(this, "تم اختيار ${engines[which]}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun showFindDialog() {
        val field = EditText(this).apply {
            hint = "اكتب كلمة للبحث عنها"
            setSingleLine(true)
        }
        AlertDialog.Builder(this)
            .setTitle("بحث داخل الصفحة")
            .setView(field)
            .setPositiveButton("بحث") { _, _ ->
                val term = field.text.toString().trim()
                if (term.isNotEmpty()) current()?.web?.findAllAsync(term)
            }
            .setNeutralButton("إلغاء التحديد") { _, _ -> current()?.web?.clearMatches() }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun translateCurrentPage() {
        val url = current()?.url.orEmpty()
        if (!url.startsWith("http")) {
            Toast.makeText(this, "افتح صفحة ويب أولاً", Toast.LENGTH_SHORT).show()
            return
        }
        val encoded = URLEncoder.encode(url, "UTF-8")
        addTab("https://translate.google.com/translate?sl=auto&tl=ar&u=$encoded", incognito = current()?.isIncognito == true)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun toggleReaderMode() {
        val web = current()?.web ?: return
        readerMode = !readerMode
        val js = if (readerMode) {
            "(function(){var old=document.getElementById('nova-reader-style');if(old)return;var s=document.createElement('style');s.id='nova-reader-style';s.innerHTML='body{max-width:780px!important;margin:24px auto!important;padding:24px!important;font-family:serif!important;font-size:20px!important;line-height:1.9!important;background:#fff!important;color:#222!important}img,video,iframe,aside,nav,footer{max-width:100%;}';document.head.appendChild(s);})();"
        } else {
            "(function(){var s=document.getElementById('nova-reader-style');if(s)s.remove();})();"
        }
        web.evaluateJavascript(js, null)
        Toast.makeText(this, if (readerMode) "تم تفعيل تنسيق القراءة" else "تم إيقاف تنسيق القراءة", Toast.LENGTH_SHORT).show()
    }

    private fun toggleDesktopMode() {
        desktopMode = !desktopMode
        prefs.edit().putBoolean("desktop_mode", desktopMode).apply()
        tabs.forEach { tab ->
            tab.web.settings.userAgentString = if (desktopMode) {
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
            } else {
                WebSettings.getDefaultUserAgent(this)
            }
            tab.web.settings.useWideViewPort = true
            tab.web.reload()
        }
        Toast.makeText(this, if (desktopMode) "تم تفعيل نسخة الكمبيوتر" else "تم الرجوع لنسخة الهاتف", Toast.LENGTH_SHORT).show()
    }

    private fun shareCurrentPage() {
        val tab = current() ?: return
        shareText("${tab.title}\n${tab.url}")
    }

    private fun showSiteInfo() {
        val tab = current() ?: return
        val uri = Uri.parse(tab.url)
        val secure = uri.scheme.equals("https", true)
        val message = "العنوان: ${tab.url}\n\nالاتصال: ${if (secure) "HTTPS مشفّر" else "غير مشفّر أو غير معروف"}\n\nملاحظة: المتصفح لا يستطيع ضمان موثوقية محتوى الموقع أو سلامة كل ملف يتم تنزيله."
        AlertDialog.Builder(this)
            .setTitle(if (secure) "معلومات الموقع" else "تحذير أمان الموقع")
            .setMessage(message)
            .setPositiveButton("نسخ العنوان") { _, _ -> copyToClipboard(tab.url) }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun openCurrentExternally() {
        val url = current()?.url.orEmpty()
        if (!url.startsWith("http")) return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            Toast.makeText(this, "لا يوجد متصفح خارجي متاح", Toast.LENGTH_SHORT).show()
        }
    }

    private fun clearBrowsingData() {
        AlertDialog.Builder(this)
            .setTitle("مسح بيانات التصفح")
            .setMessage("سيتم مسح السجل وملفات الكاش والكوكيز وبيانات المواقع المحفوظة. قد يؤدي ذلك إلى تسجيل خروجك من المواقع.")
            .setPositiveButton("مسح البيانات") { _, _ ->
                prefs.edit().putString("history", "[]").putString("bookmarks", "[]").apply()
                tabs.forEach { it.web.clearHistory(); it.web.clearCache(true); it.caughtMedia.clear() }
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
                WebStorage.getInstance().deleteAllData()
                Toast.makeText(this, "تم مسح بيانات التصفح", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showSaved(key: String, title: String) {
        val arr = JSONArray(prefs.getString(key, "[]"))
        if (arr.length() == 0) {
            AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage("لا توجد عناصر حتى الآن")
                .setPositiveButton("حسنًا", null)
                .show()
            return
        }
        val labels = Array(arr.length()) { i -> arr.optJSONObject(i)?.optString("title", "صفحة") ?: "صفحة" }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(labels) { _, which ->
                navigate(arr.optJSONObject(which)?.optString("url") ?: HOME)
            }
            .setNeutralButton("مسح الكل") { _, _ ->
                prefs.edit().putString(key, "[]").apply()
            }
            .show()
    }

    private fun showDownloads() {
        val manager = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
        val cursor = try {
            manager.query(DownloadManager.Query())
        } catch (e: Exception) {
            Toast.makeText(this, "تعذر قراءة قائمة التنزيلات: ${e.message}", Toast.LENGTH_LONG).show()
            return
        }

        val ids = mutableListOf<Long>()
        val labels = mutableListOf<String>()
        cursor?.use { c ->
            val idCol = c.getColumnIndex(DownloadManager.COLUMN_ID)
            val titleCol = c.getColumnIndex(DownloadManager.COLUMN_TITLE)
            val statusCol = c.getColumnIndex(DownloadManager.COLUMN_STATUS)
            val bytesCol = c.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
            val totalCol = c.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
            val reasonCol = c.getColumnIndex(DownloadManager.COLUMN_REASON)
            while (c.moveToNext()) {
                if (idCol < 0) continue
                val id = c.getLong(idCol)
                val title = if (titleCol >= 0) c.getString(titleCol).orEmpty() else "ملف"
                val status = if (statusCol >= 0) c.getInt(statusCol) else -1
                val done = if (bytesCol >= 0) c.getLong(bytesCol).coerceAtLeast(0) else 0L
                val total = if (totalCol >= 0) c.getLong(totalCol) else -1L
                val reason = if (reasonCol >= 0) c.getInt(reasonCol) else 0
                val percent = if (total > 0) ((done * 100) / total).toInt().coerceIn(0, 100) else -1
                val state = when (status) {
                    DownloadManager.STATUS_PENDING -> "في الانتظار"
                    DownloadManager.STATUS_RUNNING -> "جارٍ التنزيل"
                    DownloadManager.STATUS_PAUSED -> "متوقف مؤقتًا"
                    DownloadManager.STATUS_SUCCESSFUL -> "اكتمل"
                    DownloadManager.STATUS_FAILED -> "فشل (رمز $reason)"
                    else -> "حالة غير معروفة"
                }
                val size = if (total > 0) "${formatBytes(done)} / ${formatBytes(total)}" else formatBytes(done)
                ids.add(id)
                labels.add("$title\n$state${if (percent >= 0) " • $percent%" else ""} • $size")
            }
        }

        if (ids.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("تنزيلات MOHAMED")
                .setMessage("لا توجد تنزيلات مسجلة حتى الآن.")
                .setPositiveButton("تحديث") { _, _ -> showDownloads() }
                .setNegativeButton("إغلاق", null)
                .show()
            return
        }

        AlertDialog.Builder(this)
            .setTitle("تنزيلات MOHAMED (${ids.size})")
            .setItems(labels.toTypedArray()) { _, which ->
                showDownloadItemActions(ids[which])
            }
            .setPositiveButton("تحديث") { _, _ -> showDownloads() }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun formatBytes(value: Long): String {
        if (value < 1024) return "$value B"
        val kb = value / 1024.0
        if (kb < 1024) return String.format(java.util.Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(java.util.Locale.US, "%.1f MB", mb)
        return String.format(java.util.Locale.US, "%.2f GB", mb / 1024.0)
    }

    private fun showDownloadItemActions(downloadId: Long) {
        val manager = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
        val cursor = manager.query(DownloadManager.Query().setFilterById(downloadId))
        var status = -1
        var title = "الملف"
        var mime = "*/*"
        cursor?.use { c ->
            if (c.moveToFirst()) {
                val statusCol = c.getColumnIndex(DownloadManager.COLUMN_STATUS)
                val titleCol = c.getColumnIndex(DownloadManager.COLUMN_TITLE)
                val mimeCol = c.getColumnIndex(DownloadManager.COLUMN_MEDIA_TYPE)
                if (statusCol >= 0) status = c.getInt(statusCol)
                if (titleCol >= 0) title = c.getString(titleCol).orEmpty()
                if (mimeCol >= 0) mime = c.getString(mimeCol).orEmpty().ifBlank { "*/*" }
            }
        }
        val actions = if (status == DownloadManager.STATUS_SUCCESSFUL) {
            arrayOf("فتح الملف", "حذف من قائمة التنزيلات", "تحديث القائمة")
        } else {
            arrayOf("عرض تفاصيل التنزيل", "إلغاء وحذف التنزيل", "تحديث القائمة")
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(actions) { _, which ->
                when (which) {
                    0 -> {
                        if (status == DownloadManager.STATUS_SUCCESSFUL) {
                            val uri = manager.getUriForDownloadedFile(downloadId)
                            if (uri != null) {
                                try {
                                    startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                                } catch (_: Exception) {
                                    Toast.makeText(this, "لا يوجد تطبيق لفتح هذا الملف", Toast.LENGTH_SHORT).show()
                                }
                            }
                        } else {
                            Toast.makeText(this, "التنزيل ما زال قيد المعالجة", Toast.LENGTH_SHORT).show()
                        }
                    }
                    1 -> {
                        manager.remove(downloadId)
                        Toast.makeText(this, "تم حذف التنزيل", Toast.LENGTH_SHORT).show()
                        showDownloads()
                    }
                    2 -> showDownloads()
                }
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun savePage() {
        val tab = current() ?: return
        val dir = getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: run {
            Toast.makeText(this, "تعذر الوصول لمجلد الحفظ", Toast.LENGTH_SHORT).show()
            return
        }
        val fileName = "MohamedBrowser_${System.currentTimeMillis()}.mht"
        val outPath = "${dir.absolutePath}/$fileName"
        tab.web.saveWebArchive(outPath, false) { path ->
            runOnUiThread {
                Toast.makeText(
                    this,
                    if (path != null) "تم حفظ الصفحة: $fileName" else "تعذر حفظ الصفحة",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    override fun onDestroy() {
        tabs.forEach {
            it.web.stopLoading()
            it.web.destroy()
        }
        tabs.clear()
        super.onDestroy()
    }
}
