package com.mohamed.browser

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.*
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.*
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : AppCompatActivity() {
    private data class BrowserTab(val web: WebView, var title: String = "علامة تبويب", var url: String = HOME)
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
        addTab(HOME)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun textButton(label: String, action: () -> Unit): TextView {
        return TextView(this).apply {
            text = label; textSize = 18f; gravity = Gravity.CENTER
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setTextColor(fg())
            setOnClickListener { action() }
        }
    }
    private fun fg() = if (dark) Color.WHITE else Color.BLACK
    private fun bg() = if (dark) Color.rgb(24, 26, 34) else Color.rgb(247, 247, 250)
    private fun panel() = if (dark) Color.rgb(36, 39, 50) else Color.WHITE

    private fun buildUi() {
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg()) }
        toolbar = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(6), dp(8), dp(2)); setBackgroundColor(bg()) }
        val brand = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        brand.addView(TextView(this).apply {
            text = "MOHAMED BROWSER"; textSize = 17f; setTextColor(fg()); setTypeface(null, 1)
        }, LinearLayout.LayoutParams(0, dp(42), 1f))
        brand.addView(textButton("＋") { addTab(HOME) })
        brand.addView(textButton("▢") { showTabs() })
        toolbar.addView(brand)
        val addressRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(panel())
            background = rounded(panel(), 24)
        }
        address = EditText(this).apply {
            singleLine = true; textSize = 14f; setTextColor(fg()); setHintTextColor(Color.GRAY)
            hint = "ابحث أو اكتب عنوان الموقع"; setPadding(dp(12), 0, dp(8), 0)
            imeOptions = EditorInfo.IME_ACTION_GO
            setBackgroundColor(Color.TRANSPARENT)
            setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_GO || action == EditorInfo.IME_ACTION_DONE) {
                    navigate(text.toString()); true
                } else false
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
            gravity = Gravity.CENTER; setBackgroundColor(panel())
        }
        listOf("‹", "›", "⌂", "★", "↓", "⋮").forEachIndexed { index, s ->
            bottom.addView(textButton(s) {
                when (index) {
                    0 -> if (current()?.web?.canGoBack() == true) current()?.web?.goBack()
                    1 -> if (current()?.web?.canGoForward() == true) current()?.web?.goForward()
                    2 -> navigate(HOME)
                    3 -> saveBookmark()
                    4 -> showDownloads()
                    5 -> showMenu()
                }
            }, LinearLayout.LayoutParams(0, dp(52), 1f))
        }
        root.addView(bottom)
        setContentView(root)
    }

    private fun rounded(color: Int, radius: Int): android.graphics.drawable.GradientDrawable =
        android.graphics.drawable.GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }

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
            settings.setSupportMultipleWindows(false)
            settings.allowFileAccess = false
            settings.allowContentAccess = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.userAgentString = settings.userAgentString
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val uri = request.url
                    if (uri.scheme == "http" || uri.scheme == "https") return false
                    return try { startActivity(Intent(Intent.ACTION_VIEW, uri)); true } catch (_: Exception) { true }
                }
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                    if (adBlock && isAdHost(request.url.host ?: "")) {
                        return WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), null)
                    }
                    return super.shouldInterceptRequest(view, request)
                }
                override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                    address.setText(url ?: "")
                }
                override fun onPageFinished(view: WebView, url: String?) {
                    val tab = tabs.firstOrNull { it.web === view } ?: return
                    tab.url = url ?: tab.url
                    tab.title = view.title?.take(45) ?: "صفحة"
                    if (tabs.indexOf(tab) == active) address.setText(tab.url)
                    addHistory(tab.title, tab.url)
                    refreshTabs()
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message?): Boolean {
                    if (isUserGesture) {
                        val transport = resultMsg?.obj as? WebView.WebViewTransport
                        val newTab = createWebView()
                        addTabWithView(newTab, "about:blank")
                        transport?.webView = newTab
                        resultMsg?.sendToTarget()
                        return true
                    }
                    return false
                }
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    // Progress is intentionally kept lightweight for mobile performance.
                }
            }
            setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                download(url, userAgent, contentDisposition, mimeType)
            }
        }
    }

    private fun isAdHost(host: String): Boolean =
        blockedHosts.any { host == it || host.endsWith(".$it") } ||
            host.startsWith("ad.") || host.startsWith("ads.")

    private fun current(): BrowserTab? = tabs.getOrNull(active)

    private fun addTab(url: String) {
        val web = createWebView()
        addTabWithView(web, url)
    }
    private fun addTabWithView(web: WebView, url: String) {
        tabs.add(BrowserTab(web))
        active = tabs.lastIndex
        webHolder.removeAllViews()
        webHolder.addView(web, FrameLayout.LayoutParams(-1, -1))
        web.loadUrl(url)
        refreshTabs()
    }
    private fun switchTab(index: Int) {
        if (index !in tabs.indices) return
        active = index
        webHolder.removeAllViews()
        webHolder.addView(tabs[index].web, FrameLayout.LayoutParams(-1, -1))
        address.setText(tabs[index].url)
        refreshTabs()
    }
    private fun closeTab(index: Int) {
        if (tabs.size <= 1) { tabs[index].web.loadUrl(HOME); return }
        tabs[index].web.stopLoading()
        tabs[index].web.destroy()
        tabs.removeAt(index)
        active = (index.coerceAtMost(tabs.lastIndex)).coerceAtLeast(0)
        switchTab(active)
    }
    private fun refreshTabs() {
        tabRow.removeAllViews()
        tabs.forEachIndexed { i, tab ->
            val chip = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(if (i == active) panel() else bg(), 16)
                setPadding(dp(10), dp(2), dp(4), dp(2))
            }
            chip.addView(TextView(this).apply {
                text = (tab.title.ifBlank { "تبويب" }).take(16)
                setTextColor(fg()); textSize = 12f
                setOnClickListener { switchTab(i) }
            })
            chip.addView(TextView(this).apply {
                text = " × "; setTextColor(fg()); setOnClickListener { closeTab(i) }
            })
            tabRow.addView(chip, LinearLayout.LayoutParams(-2, dp(34)).apply { setMargins(dp(3), dp(4), dp(3), dp(4)) })
        }
    }
    private fun navigate(raw: String) {
        val value = raw.trim()
        if (value.isEmpty()) return
        val url = when {
            value.startsWith("https://") || value.startsWith("http://") -> value
            value.contains(".") && !value.contains(" ") -> "https://$value"
            else -> "https://www.google.com/search?q=" + URLEncoder.encode(value, "UTF-8")
        }
        current()?.web?.loadUrl(url)
    }

    private fun addHistory(title: String, url: String) {
        if (!url.startsWith("http")) return
        val arr = JSONArray(prefs.getString("history", "[]"))
        val item = JSONObject().put("title", title).put("url", url).put("time", System.currentTimeMillis())
        val next = JSONArray().put(item)
        for (i in 0 until minOf(arr.length(), 499)) {
            val old = arr.optJSONObject(i) ?: continue
            if (old.optString("url") != url) next.put(old)
        }
        prefs.edit().putString("history", next.toString()).apply()
    }
    private fun saveBookmark() {
        val tab = current() ?: return
        val arr = JSONArray(prefs.getString("bookmarks", "[]"))
        for (i in 0 until arr.length()) if (arr.optJSONObject(i)?.optString("url") == tab.url) {
            Toast.makeText(this, "الموقع موجود بالفعل في المفضلة", Toast.LENGTH_SHORT).show(); return
        }
        arr.put(JSONObject().put("title", tab.title).put("url", tab.url))
        prefs.edit().putString("bookmarks", arr.toString()).apply()
        Toast.makeText(this, "تمت إضافة الموقع للمفضلة", Toast.LENGTH_SHORT).show()
    }

    private fun download(url: String, userAgent: String, disposition: String, mime: String) {
        try {
            val request = DownloadManager.Request(Uri.parse(url))
                .setTitle(URLUtil.guessFileName(url, disposition, mime))
                .setDescription("MOHAMED BROWSER")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, URLUtil.guessFileName(url, disposition, mime))
                .setAllowedOverMetered(true).setAllowedOverRoaming(false)
            if (userAgent.isNotBlank()) request.addRequestHeader("User-Agent", userAgent)
            val cookie = CookieManager.getInstance().getCookie(url)
            if (!cookie.isNullOrBlank()) request.addRequestHeader("Cookie", cookie)
            val manager = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
            manager.enqueue(request)
            Toast.makeText(this, "بدأ التحميل — راجع إشعارات الهاتف", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "تعذر بدء التحميل: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun showTabs() {
        val labels = tabs.mapIndexed { i, t -> "${i + 1}. ${t.title}" }.toTypedArray()
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle("علامات التبويب")
            .setItems(labels) { _, which -> switchTab(which) }
            .setPositiveButton("تبويب جديد") { _, _ -> addTab(HOME) }
            .setNegativeButton("إغلاق", null).show()
    }
    private fun showMenu() {
        val items = arrayOf("المفضلة", "سجل التصفح", "التنزيلات", "حفظ الصفحة دون إنترنت", "الوضع الليلي / النهاري",
            "حاجب الإعلانات: ${if (adBlock) "مفعّل" else "متوقف"}", "مسح سجل التصفح", "تسجيل الدخول إلى Google")
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle("القائمة")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> showSaved("bookmarks", "المفضلة")
                    1 -> showSaved("history", "سجل التصفح")
                    2 -> showDownloads()
                    3 -> savePage()
                    4 -> { dark = !dark; prefs.edit().putBoolean("dark", dark).apply(); recreate() }
                    5 -> { adBlock = !adBlock; prefs.edit().putBoolean("adblock", adBlock).apply(); Toast.makeText(this, "تم تحديث حاجب الإعلانات", Toast.LENGTH_SHORT).show() }
                    6 -> { prefs.edit().putString("history", "[]").apply(); Toast.makeText(this, "تم مسح السجل", Toast.LENGTH_SHORT).show() }
                    7 -> openGoogleSignInInfo()
                }
            }.show()
    }
    private fun showSaved(key: String, title: String) {
        val arr = JSONArray(prefs.getString(key, "[]"))
        if (arr.length() == 0) {
            androidx.appcompat.app.AlertDialog.Builder(this).setTitle(title).setMessage("لا توجد عناصر حتى الآن").setPositiveButton("حسنًا", null).show(); return
        }
        val labels = Array(arr.length()) { i -> arr.optJSONObject(i)?.optString("title", "صفحة") ?: "صفحة" }
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle(title).setItems(labels) { _, which ->
            navigate(arr.optJSONObject(which)?.optString("url") ?: HOME)
        }.setNeutralButton("مسح الكل") { _, _ -> prefs.edit().putString(key, "[]").apply() }.show()
    }
    private fun showDownloads() {
        val manager = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
        val intent = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)
        try { startActivity(intent) } catch (_: Exception) {
            Toast.makeText(this, "افتح مجلد Download لمشاهدة الملفات", Toast.LENGTH_LONG).show()
        }
    }
    private fun savePage() {
        val tab = current() ?: return
        val fileName = "MohamedBrowser_${System.currentTimeMillis()}.mht"
        tab.web.saveWebArchive(getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)?.absolutePath + "/" + fileName, false) { path ->
            runOnUiThread {
                Toast.makeText(this, if (path != null) "تم حفظ الصفحة: $fileName" else "تعذر حفظ الصفحة", Toast.LENGTH_LONG).show()
            }
        }
    }
    private fun openGoogleSignInInfo() {
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("حساب Google")
            .setMessage("تسجيل الدخول الآمن والمزامنة يحتاجان إعداد OAuth خاصًا بالتطبيق من Google Cloud Console. يمكنك استخدام مواقع Google من المتصفح الآن، وسنضيف المزامنة بعد إعداد بيانات OAuth الخاصة بالتطبيق.")
            .setPositiveButton("فتح Google") { _, _ -> navigate("https://accounts.google.com/") }
            .setNegativeButton("إلغاء", null).show()
    }
    override fun onBackPressed() {
        if (current()?.web?.canGoBack() == true) current()?.web?.goBack() else if (tabs.size > 1) closeTab(active) else super.onBackPressed()
    }
    override fun onDestroy() {
        tabs.forEach { it.web.stopLoading(); it.web.destroy() }
        tabs.clear()
        super.onDestroy()
    }
}
