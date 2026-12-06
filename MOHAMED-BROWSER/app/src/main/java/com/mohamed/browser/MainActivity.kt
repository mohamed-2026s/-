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
import android.view.View
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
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
        val caughtMedia: LinkedHashSet<String> = linkedSetOf()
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

    private var dark = true
    private var adBlock = true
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
        // NOVA supports downloads exposed directly by websites through Android WebView.
        // YouTube videos must use YouTube's own offline/download features where available.
        private val quickExtractors = emptyList<Pair<String, String>>()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dark = prefs.getBoolean("dark", true)
        adBlock = prefs.getBoolean("adblock", true)

        buildUi()
        setupBackHandler()
        addTab(HOME, incognito = false)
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
    private fun accent(): Int = Color.rgb(66, 133, 244)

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
            setPadding(dp(5), dp(3), dp(5), 0)
            setBackgroundColor(bg())
        }

        val addressRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = sharpBox(panel(), 8)
            setPadding(dp(4), 0, dp(2), 0)
        }

        address = EditText(this).apply {
            isSingleLine = true
            maxLines = 1
            textSize = 14f
            setTextColor(fg())
            setHintTextColor(Color.GRAY)
            hint = "ابحث أو اكتب الرابط في NOVA..."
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
        addressRow.addView(actionButton("＋", 19f) { addTab(HOME, incognito = false) })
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
                        2 -> navigate(HOME)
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
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(true)
            settings.allowFileAccess = false
            settings.allowContentAccess = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW

            if (incognito) {
                settings.cacheMode = WebSettings.LOAD_NO_CACHE
            }

            setOnLongClickListener { view ->
                val hit = (view as? WebView)?.hitTestResult ?: return@setOnLongClickListener false
                handleLongPressHit(hit)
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

                    if (isInterestingMediaUrl(fullUrl)) {
                        runOnUiThread {
                            tabs.firstOrNull { it.web === view }?.caughtMedia?.add(fullUrl)
                        }
                    }

                    return super.shouldInterceptRequest(view, request)
                }

                override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                    val tab = tabs.firstOrNull { it.web === view } ?: return
                    if (!url.isNullOrBlank()) {
                        tab.url = url
                        if (tabs.indexOf(tab) == active) {
                            address.setText(url)
                            progressBar.visibility = View.VISIBLE
                            progressBar.progress = 10
                        }
                    }
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    val tab = tabs.firstOrNull { it.web === view } ?: return
                    tab.url = url ?: tab.url
                    val pageTitle = view.title?.trim()
                    if (!pageTitle.isNullOrBlank()) {
                        tab.title = pageTitle.take(45)
                    }
                    view.settings.textZoom = tab.textZoom
                    if (tabs.indexOf(tab) == active) {
                        address.setText(tab.url)
                        progressBar.progress = 100
                        progressBar.postDelayed({ progressBar.visibility = View.GONE }, 250)
                    }
                    if (!tab.isIncognito) {
                        addHistory(tab.title, tab.url)
                    }
                    refreshTabs()
                }
            }

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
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

    private fun showLinkOrImageMenu(url: String, isImage: Boolean) {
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
            .setMessage(url)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> addTab(url, incognito = false)
                    1 -> addTab(url, incognito = true)
                    2 -> showPreviewDialog(url)
                    3 -> copyToClipboard(url)
                    4 -> {
                        val fileName = URLUtil.guessFileName(url, null, null)
                            .ifBlank { "NOVA_${System.currentTimeMillis()}" }
                        startDownloadRequest(url, fileName, current()?.web?.settings?.userAgentString.orEmpty(), "")
                    }
                    5 -> shareText(url)
                    6 -> addTab(url, incognito = false)
                    7 -> {
                        val fileName = URLUtil.guessFileName(url, null, "image/*")
                            .ifBlank { "NOVA_IMG_${System.currentTimeMillis()}.jpg" }
                        startDownloadRequest(url, fileName, current()?.web?.settings?.userAgentString.orEmpty(), "image/*")
                    }
                }
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun showImageLongPressMenu(imageUrl: String) {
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
            .setMessage(imageUrl)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> addTab(imageUrl, incognito = false)
                    1 -> addTab(imageUrl, incognito = true)
                    2 -> showPreviewDialog(imageUrl)
                    3 -> copyToClipboard(imageUrl)
                    4 -> {
                        val fileName = URLUtil.guessFileName(imageUrl, null, "image/*")
                            .ifBlank { "NOVA_IMG_${System.currentTimeMillis()}.jpg" }
                        startDownloadRequest(imageUrl, fileName, current()?.web?.settings?.userAgentString.orEmpty(), "image/*")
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
                    .ifBlank { "NOVA_${System.currentTimeMillis()}" }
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

    private fun isInterestingMediaUrl(url: String): Boolean {
        val lower = url.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
        return mediaExtensions.any { ext ->
            lower.contains("$ext?") || lower.endsWith(ext) || lower.contains("$ext&")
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
        address.setText(tab.url)
    }

    private fun addTab(url: String, incognito: Boolean = false) {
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
            else -> "https://www.google.com/search?q=" + URLEncoder.encode(value, "UTF-8")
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
        val host = runCatching { Uri.parse(tab?.url.orEmpty()).host.orEmpty().lowercase() }.getOrDefault("")
        if ((host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtu.be") &&
            tab?.caughtMedia.isNullOrEmpty()
        ) {
            AlertDialog.Builder(this)
                .setTitle("تنزيل من YouTube")
                .setMessage("يوتيوب لا يوفّر رابط ملف فيديو مباشرًا للمتصفح عادةً. استخدم ميزة التنزيل أو المشاهدة بلا إنترنت داخل تطبيق أو موقع YouTube عندما تكون متاحة. لن يحاول NOVA تجاوز حماية المحتوى أو قيود التنزيل.")
                .setPositiveButton("فتح YouTube") { _, _ -> addTab("https://www.youtube.com", false) }
                .setNegativeButton("إغلاق", null)
                .show()
            return
        }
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
                                .ifBlank { "NOVA_${System.currentTimeMillis()}" }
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
        val list = current()?.caughtMedia?.toList().orEmpty()
        if (list.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("الروابط الملتقطة")
                .setMessage("لم يتم التقاط روابط مباشرة بعد في هذه الصفحة.")
                .setPositiveButton("حسنًا", null)
                .show()
            return
        }

        val labels = list.mapIndexed { idx, mediaUrl ->
            val name = URLUtil.guessFileName(mediaUrl, null, null)
            "${idx + 1}. $name\n$mediaUrl"
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("الروابط الملتقطة (${list.size})")
            .setItems(labels) { _, which ->
                val url = list[which]
                val fileName = URLUtil.guessFileName(url, null, null)
                    .ifBlank { "NOVA_MEDIA_${System.currentTimeMillis()}" }
                AlertDialog.Builder(this)
                    .setTitle("إجراء على الرابط")
                    .setMessage(url)
                    .setPositiveButton("تحميل مباشر") { _, _ ->
                        startDownloadRequest(url, fileName, current()?.web?.settings?.userAgentString.orEmpty(), "")
                    }
                    .setNeutralButton("نسخ") { _, _ -> copyToClipboard(url) }
                    .setNegativeButton("مشاركة") { _, _ -> shareText(url) }
                    .show()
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
        val fileName = rawName.ifBlank { "NOVA_BROWSER_${System.currentTimeMillis()}" }

        AlertDialog.Builder(this)
            .setTitle("تأكيد التحميل")
            .setMessage("اسم الملف: $fileName")
            .setPositiveButton("تحميل") { _, _ ->
                startDownloadRequest(url, fileName, userAgent, mime)
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun startDownloadRequest(url: String, fileName: String, userAgent: String, mime: String) {
        val scheme = runCatching { Uri.parse(url).scheme?.lowercase() }.getOrNull()
        if (scheme != "http" && scheme != "https") {
            Toast.makeText(this, "رابط التحميل غير مدعوم. يلزم رابط HTTP أو HTTPS مباشر.", Toast.LENGTH_LONG).show()
            return
        }
        try {
            val request = DownloadManager.Request(Uri.parse(url))
                .setTitle(fileName)
                .setDescription("NOVA BROWSER")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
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
            .setPositiveButton("تبويب عادي") { _, _ -> addTab(HOME, incognito = false) }
            .setNeutralButton("تبويب متخفي") { _, _ -> addTab(HOME, incognito = true) }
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
            "التحميل المدمج",
            "الروابط الملتقطة للصفحة",
            "سجل التصفح",
            "التنزيلات",
            "حفظ الصفحة دون إنترنت",
            "الوضع الليلي / النهاري",
            "حاجب الإعلانات: ${if (adBlock) "مفعّل" else "متوقف"}",
            "مسح سجل التصفح",
            "بحث داخل الصفحة",
            "مشاركة الصفحة الحالية"
        )
        AlertDialog.Builder(this)
            .setTitle("القائمة")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> adjustZoom(15)
                    1 -> adjustZoom(-15)
                    2 -> adjustZoom(0)
                    3 -> addTab(HOME, incognito = true)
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
                    15 -> shareCurrentPage()
                }
            }
            .show()
    }

    private fun showFindDialog() {
        val field = EditText(this).apply {
            hint = "اكتب كلمة للبحث عنها"
            setSingleLine(true)
            setTextColor(fg())
        }
        AlertDialog.Builder(this)
            .setTitle("بحث داخل الصفحة")
            .setView(field)
            .setPositiveButton("بحث") { _, _ ->
                val query = field.text.toString().trim()
                if (query.isNotEmpty()) {
                    current()?.web?.findAllAsync(query)
                    current()?.web?.setFindListener { activeMatchOrdinal, numberOfMatches, isDoneCounting ->
                        if (isDoneCounting) {
                            Toast.makeText(
                                this,
                                if (numberOfMatches > 0) "النتائج: $numberOfMatches" else "لا توجد نتائج",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            }
            .setNeutralButton("إلغاء البحث") { _, _ -> current()?.web?.clearMatches() }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun shareCurrentPage() {
        val tab = current() ?: return
        val shareValue = if (tab.title.isBlank()) tab.url else "${tab.title}\n${tab.url}"
        shareText(shareValue)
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
        val intent = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)
        try {
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "افتح مجلد Download لمشاهدة الملفات", Toast.LENGTH_LONG).show()
        }
    }

    private fun savePage() {
        val tab = current() ?: return
        val dir = getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: run {
            Toast.makeText(this, "تعذر الوصول لمجلد الحفظ", Toast.LENGTH_SHORT).show()
            return
        }
        val fileName = "NovaBrowser_${System.currentTimeMillis()}.mht"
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
