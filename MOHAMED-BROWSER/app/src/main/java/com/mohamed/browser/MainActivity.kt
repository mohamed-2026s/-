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
        val caughtMedia: LinkedHashSet<String> = linkedSetOf()
    )

    private val tabs = mutableListOf<BrowserTab>()
    private var active = 0

    private lateinit var root: LinearLayout
    private lateinit var toolbar: LinearLayout
    private lateinit var tabStrip: HorizontalScrollView
    private lateinit var tabRow: LinearLayout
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
            ".pdf", ".zip", ".rar", ".7z", ".apk"
        )
        private val downloaderSites = listOf(
            "Loader.to" to "https://loader.to/api/button/?url=",
            "SaveFrom" to "https://en.savefrom.net/1-youtube-video-downloader-3/",
            "Y2Mate" to "https://www.y2mate.is/",
            "SSYouTube" to "https://ssyoutube.com/"
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dark = prefs.getBoolean("dark", true)
        adBlock = prefs.getBoolean("adblock", true)

        buildUi()
        setupBackHandler()
        addTab(HOME)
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

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun fg(): Int = if (dark) Color.WHITE else Color.rgb(25, 25, 28)
    private fun bg(): Int = if (dark) Color.rgb(15, 17, 22) else Color.rgb(241, 243, 247)
    private fun panel(): Int = if (dark) Color.rgb(28, 31, 39) else Color.WHITE

    private fun sharpBox(color: Int, radiusDp: Int = 6): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
        }

    private fun miniButton(label: String, size: Float = 14f, action: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = size
            gravity = Gravity.CENTER
            setPadding(dp(5), dp(2), dp(5), dp(2))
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
            setPadding(dp(4), dp(2), dp(4), dp(1))
            setBackgroundColor(bg())
        }

        val addressRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = sharpBox(panel(), 6)
            setPadding(dp(3), 0, dp(2), 0)
        }

        address = EditText(this).apply {
            isSingleLine = true
            maxLines = 1
            textSize = 12.5f
            setTextColor(fg())
            setHintTextColor(Color.GRAY)
            hint = "ابحث أو اكتب الرابط..."
            setPadding(dp(6), 0, dp(4), 0)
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

        addressRow.addView(address, LinearLayout.LayoutParams(0, dp(30), 1f))
        addressRow.addView(miniButton("↻", 13f) { current()?.web?.reload() })
        addressRow.addView(miniButton("＋", 15f) { addTab(HOME) })
        addressRow.addView(miniButton("▢", 13f) { showTabs() })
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
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(1) }
        )

        root.addView(toolbar)

        webHolder = FrameLayout(this).apply { setBackgroundColor(Color.WHITE) }
        root.addView(webHolder, LinearLayout.LayoutParams(-1, 0, 1f))

        bottom = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            setBackgroundColor(panel())
            setPadding(0, 0, 0, 0)
        }

        listOf("‹", "›", "⌂", "★", "↓", "⋮").forEachIndexed { index, label ->
            bottom.addView(
                miniButton(label, 14.5f) {
                    when (index) {
                        0 -> if (current()?.web?.canGoBack() == true) current()?.web?.goBack()
                        1 -> if (current()?.web?.canGoForward() == true) current()?.web?.goForward()
                        2 -> navigate(HOME)
                        3 -> showBookmarksDialog()
                        4 -> openDownloadHub()
                        5 -> showMenu()
                    }
                },
                LinearLayout.LayoutParams(0, dp(34), 1f)
            )
        }

        root.addView(bottom)
        setContentView(root)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView {
        return WebView(this).apply {
            setBackgroundColor(Color.WHITE)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.loadsImagesAutomatically = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(true)
            settings.allowFileAccess = false
            settings.allowContentAccess = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW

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
                    if (tabs.indexOf(tab) == active) {
                        address.setText(tab.url)
                    }
                    addHistory(tab.title, tab.url)
                    refreshTabs()
                }
            }

            webChromeClient = object : WebChromeClient() {
                override fun onCreateWindow(
                    view: WebView?,
                    isDialog: Boolean,
                    isUserGesture: Boolean,
                    resultMsg: Message?
                ): Boolean {
                    if (!isUserGesture) return false
                    val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                    val newTabView = createWebView()
                    tabs.add(BrowserTab(newTabView, title = "تبويب جديد", url = "about:blank"))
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
        webHolder.removeAllViews()
        webHolder.addView(tab.web, FrameLayout.LayoutParams(-1, -1))
        address.setText(tab.url)
    }

    private fun addTab(url: String) {
        val web = createWebView()
        val tab = BrowserTab(web, url = url)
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
            val chip = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = sharpBox(if (i == active) panel() else bg(), 5)
                setPadding(dp(5), dp(1), dp(2), dp(1))
            }
            chip.addView(
                TextView(this).apply {
                    text = (tab.title.ifBlank { "تبويب" }).take(14)
                    setTextColor(fg())
                    textSize = 10.5f
                    setOnClickListener { switchTab(i) }
                }
            )
            chip.addView(
                TextView(this).apply {
                    text = " ×"
                    setTextColor(fg())
                    textSize = 11f
                    setOnClickListener { closeTab(i) }
                }
            )
            tabRow.addView(
                chip,
                LinearLayout.LayoutParams(-2, dp(20)).apply {
                    setMargins(dp(1.5.toInt()), dp(1), dp(1.5.toInt()), dp(1))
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

    private fun openDownloadHub() {
        val tab = current()
        val pageUrl = tab?.url.orEmpty()
        val caught = tab?.caughtMedia?.toList().orEmpty()

        val candidateUrl = caught.firstOrNull() ?: pageUrl
        if (candidateUrl.isBlank() || !candidateUrl.startsWith("http")) {
            showDownloads()
            return
        }

        val items = mutableListOf(
            "تحميل مباشر عبر المتصفح",
            "نسخ الرابط الحالي"
        )
        downloaderSites.forEach { (siteName, _) ->
            items.add("فتح في موقع التحميل: $siteName")
        }
        if (caught.isNotEmpty()) {
            items.add("عرض الروابط الملتقطة (${caught.size})")
        }

        AlertDialog.Builder(this)
            .setTitle("التحميل وجلب الروابط")
            .setMessage("الرابط:\n$candidateUrl")
            .setItems(items.toTypedArray()) { _, which ->
                when (which) {
                    0 -> {
                        val fileName = URLUtil.guessFileName(candidateUrl, null, null)
                            .ifBlank { "MOHAMED_FILE_${System.currentTimeMillis()}" }
                        startDownloadRequest(
                            candidateUrl,
                            fileName,
                            tab?.web?.settings?.userAgentString.orEmpty(),
                            ""
                        )
                    }
                    1 -> copyToClipboard(candidateUrl)
                    else -> {
                        val siteIndex = which - 2
                        if (siteIndex in downloaderSites.indices) {
                            launchDownloaderSite(downloaderSites[siteIndex].second, candidateUrl)
                        } else {
                            showCaughtMediaDialog()
                        }
                    }
                }
            }
            .setNeutralButton("التنزيلات") { _, _ -> showDownloads() }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun launchDownloaderSite(baseSiteUrl: String, targetMediaUrl: String) {
        copyToClipboard(targetMediaUrl)
        val finalUrl = if (baseSiteUrl.endsWith("=")) {
            baseSiteUrl + URLEncoder.encode(targetMediaUrl, "UTF-8")
        } else {
            baseSiteUrl
        }
        addTab(finalUrl)
        Toast.makeText(
            this,
            "تم نسخ الرابط وفتح موقع التحميل — الصقه إذا طلب الموقع ذلك",
            Toast.LENGTH_LONG
        ).show()
    }

    private fun copyToClipboard(text: String) {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("link", text))
        Toast.makeText(this, "تم نسخ الرابط", Toast.LENGTH_SHORT).show()
    }

    private fun showCaughtMediaDialog() {
        val list = current()?.caughtMedia?.toList().orEmpty()
        if (list.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("الروابط والوسائط الملتقطة")
                .setMessage("لم يتم التقاط روابط مباشرة بعد في هذه الصفحة.")
                .setPositiveButton("حسنًا", null)
                .show()
            return
        }

        val labels = list.mapIndexed { idx, mediaUrl ->
            val shortName = URLUtil.guessFileName(mediaUrl, null, null)
            "${idx + 1}. $shortName\n$mediaUrl"
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("الروابط الملتقطة (${list.size})")
            .setItems(labels) { _, which ->
                showMediaActionDialog(list[which])
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun showMediaActionDialog(mediaUrl: String) {
        val fileName = URLUtil.guessFileName(mediaUrl, null, null)
            .ifBlank { "MOHAMED_MEDIA_${System.currentTimeMillis()}" }

        AlertDialog.Builder(this)
            .setTitle("خيارات الرابط الملتقط")
            .setMessage("الملف: $fileName\n\nالرابط:\n$mediaUrl")
            .setPositiveButton("تحميل مباشر") { _, _ ->
                startDownloadRequest(mediaUrl, fileName, current()?.web?.settings?.userAgentString.orEmpty(), "")
            }
            .setNeutralButton("فتح في موقع تحميل") { _, _ ->
                launchDownloaderSite(downloaderSites.first().second, mediaUrl)
            }
            .setNegativeButton("نسخ") { _, _ ->
                copyToClipboard(mediaUrl)
            }
            .show()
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

    private fun startDownloadRequest(url: String, fileName: String, userAgent: String, mime: String) {
        try {
            val request = DownloadManager.Request(Uri.parse(url))
                .setTitle(fileName)
                .setDescription("MOHAMED BROWSER")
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
        val labels = tabs.mapIndexed { i, t -> "${i + 1}. ${t.title}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("علامات التبويب")
            .setItems(labels) { _, which -> switchTab(which) }
            .setPositiveButton("تبويب جديد") { _, _ -> addTab(HOME) }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun showMenu() {
        val items = arrayOf(
            "الإشارات المرجعية",
            "حفظ الصفحة في الإشارات المرجعية",
            "التحميل وجلب الروابط",
            "الروابط الملتقطة للصفحة",
            "سجل التصفح",
            "التنزيلات",
            "حفظ الصفحة دون إنترنت",
            "الوضع الليلي / النهاري",
            "حاجب الإعلانات: ${if (adBlock) "مفعّل" else "متوقف"}",
            "مسح سجل التصفح"
        )
        AlertDialog.Builder(this)
            .setTitle("القائمة")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> showBookmarksDialog()
                    1 -> saveCurrentBookmark()
                    2 -> openDownloadHub()
                    3 -> showCaughtMediaDialog()
                    4 -> showSaved("history", "سجل التصفح")
                    5 -> showDownloads()
                    6 -> savePage()
                    7 -> {
                        dark = !dark
                        prefs.edit().putBoolean("dark", dark).apply()
                        recreate()
                    }
                    8 -> {
                        adBlock = !adBlock
                        prefs.edit().putBoolean("adblock", adBlock).apply()
                        Toast.makeText(this, "تم تحديث حاجب الإعلانات", Toast.LENGTH_SHORT).show()
                    }
                    9 -> {
                        prefs.edit().putString("history", "[]").apply()
                        Toast.makeText(this, "تم مسح السجل", Toast.LENGTH_SHORT).show()
                    }
                }
            }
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
