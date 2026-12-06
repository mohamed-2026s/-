package com.mohamed.browser

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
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
        var title: String = "علامة تبويب",
        var url: String = HOME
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
                when {
                    web?.canGoBack() == true -> web.goBack()
                    tabs.size > 1 -> closeTab(active)
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun fg(): Int = if (dark) Color.WHITE else Color.BLACK
    private fun bg(): Int = if (dark) Color.rgb(24, 26, 34) else Color.rgb(247, 247, 250)
    private fun panel(): Int = if (dark) Color.rgb(36, 39, 50) else Color.WHITE

    private fun rounded(color: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
        }

    private fun textButton(label: String, action: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 18f
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setTextColor(fg())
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
            setPadding(dp(8), dp(6), dp(8), dp(2))
            setBackgroundColor(bg())
        }

        val brand = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        brand.addView(
            TextView(this).apply {
                text = "MOHAMED BROWSER"
                textSize = 17f
                setTextColor(fg())
                setTypeface(null, android.graphics.Typeface.BOLD)
            },
            LinearLayout.LayoutParams(0, dp(42), 1f)
        )
        brand.addView(textButton("＋") { addTab(HOME) })
        brand.addView(textButton("▢") { showTabs() })
        toolbar.addView(brand)

        val addressRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(panel(), 24)
        }

        address = EditText(this).apply {
            isSingleLine = true
            maxLines = 1
            textSize = 14f
            setTextColor(fg())
            setHintTextColor(Color.GRAY)
            hint = "ابحث أو اكتب عنوان الموقع"
            setPadding(dp(12), 0, dp(8), 0)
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

        addressRow.addView(address, LinearLayout.LayoutParams(0, dp(46), 1f))
        addressRow.addView(textButton("↻") { current()?.web?.reload() })
        toolbar.addView(addressRow)

        tabStrip = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        tabRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tabStrip.addView(tabRow)
        toolbar.addView(tabStrip)

        root.addView(toolbar)

        webHolder = FrameLayout(this).apply { setBackgroundColor(Color.WHITE) }
        root.addView(webHolder, LinearLayout.LayoutParams(-1, 0, 1f))

        bottom = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            setBackgroundColor(panel())
        }

        listOf("‹", "›", "⌂", "★", "↓", "⋮").forEachIndexed { index, label ->
            bottom.addView(
                textButton(label) {
                    when (index) {
                        0 -> if (current()?.web?.canGoBack() == true) current()?.web?.goBack()
                        1 -> if (current()?.web?.canGoForward() == true) current()?.web?.goForward()
                        2 -> navigate(HOME)
                        3 -> saveBookmark()
                        4 -> showDownloads()
                        5 -> showMenu()
                    }
                },
                LinearLayout.LayoutParams(0, dp(52), 1f)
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
            tabs[index].web.loadUrl(HOME)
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
                background = rounded(if (i == active) panel() else bg(), 16)
                setPadding(dp(10), dp(2), dp(4), dp(2))
            }
            chip.addView(
                TextView(this).apply {
                    text = (tab.title.ifBlank { "تبويب" }).take(16)
                    setTextColor(fg())
                    textSize = 12f
                    setOnClickListener { switchTab(i) }
                }
            )
            chip.addView(
                TextView(this).apply {
                    text = " × "
                    setTextColor(fg())
                    setOnClickListener { closeTab(i) }
                }
            )
            tabRow.addView(
                chip,
                LinearLayout.LayoutParams(-2, dp(34)).apply {
                    setMargins(dp(3), dp(4), dp(3), dp(4))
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

    private fun saveBookmark() {
        val tab = current() ?: return
        val arr = JSONArray(prefs.getString("bookmarks", "[]"))
        for (i in 0 until arr.length()) {
            if (arr.optJSONObject(i)?.optString("url") == tab.url) {
                Toast.makeText(this, "الموقع موجود بالفعل في المفضلة", Toast.LENGTH_SHORT).show()
                return
            }
        }
        arr.put(JSONObject().put("title", tab.title).put("url", tab.url))
        prefs.edit().putString("bookmarks", arr.toString()).apply()
        Toast.makeText(this, "تمت إضافة الموقع للمفضلة", Toast.LENGTH_SHORT).show()
    }

    private fun download(url: String, userAgent: String, disposition: String, mime: String) {
        try {
            val fileName = URLUtil.guessFileName(url, disposition, mime)
            val request = DownloadManager.Request(Uri.parse(url))
                .setTitle(fileName)
                .setDescription("MOHAMED BROWSER")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(false)

            if (!mime.isNullOrBlank()) {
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
            "المفضلة",
            "سجل التصفح",
            "التنزيلات",
            "حفظ الصفحة دون إنترنت",
            "الوضع الليلي / النهاري",
            "حاجب الإعلانات: ${if (adBlock) "مفعّل" else "متوقف"}",
            "مسح سجل التصفح",
            "تسجيل الدخول إلى Google"
        )
        AlertDialog.Builder(this)
            .setTitle("القائمة")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> showSaved("bookmarks", "المفضلة")
                    1 -> showSaved("history", "سجل التصفح")
                    2 -> showDownloads()
                    3 -> savePage()
                    4 -> {
                        dark = !dark
                        prefs.edit().putBoolean("dark", dark).apply()
                        recreate()
                    }
                    5 -> {
                        adBlock = !adBlock
                        prefs.edit().putBoolean("adblock", adBlock).apply()
                        Toast.makeText(this, "تم تحديث حاجب الإعلانات", Toast.LENGTH_SHORT).show()
                    }
                    6 -> {
                        prefs.edit().putString("history", "[]").apply()
                        Toast.makeText(this, "تم مسح السجل", Toast.LENGTH_SHORT).show()
                    }
                    7 -> openGoogleSignInInfo()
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

    private fun openGoogleSignInInfo() {
        AlertDialog.Builder(this)
            .setTitle("حساب Google")
            .setMessage("تسجيل الدخول الآمن والمزامنة يحتاجان إعداد OAuth خاصًا بالتطبيق من Google Cloud Console. يمكنك استخدام مواقع Google من المتصفح الآن، وسنضيف المزامنة بعد إعداد بيانات OAuth الخاصة بالتطبيق.")
            .setPositiveButton("فتح Google") { _, _ -> navigate("https://accounts.google.com/") }
            .setNegativeButton("إلغاء", null)
            .show()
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
