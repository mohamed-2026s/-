package com.mohamed.browser

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.*
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.*
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.ProfileStore
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CustomCredential
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

class MainActivity : AppCompatActivity() {
    private data class BrowserTab(
        val web: WebView,
        var title: String = "علامة تبويب",
        var url: String = HOME,
        var incognito: Boolean = false,
        var desktop: Boolean = false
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
    private var progress: ProgressBar? = null
    private var dark = true
    private var adBlock = true
    private var desktopDefault = false
    private var floatingDownloads: TextView? = null
    private var syncListener: ListenerRegistration? = null
    private val prefs by lazy { getSharedPreferences("browser_data", MODE_PRIVATE) }

    companion object {
        private const val HOME = "https://www.google.com"
        private const val PRIVATE_PROFILE = "mohamed_browser_private_session"
        private val blockedHosts = setOf(
            "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
            "adnxs.com", "adsystem.com", "popads.net", "popcash.net", "taboola.com",
            "outbrain.com", "scorecardresearch.com", "adform.net", "adroll.com", "zedo.com"
        )
        private const val MOBILE_UA = "Mozilla/5.0 (Linux; Android 12; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
        private const val DESKTOP_UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dark = prefs.getBoolean("dark", true)
        adBlock = prefs.getBoolean("adblock", true)
        desktopDefault = prefs.getBoolean("desktop", false)
        clearStalePrivateSession()
        buildUi()
        addTab(HOME)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val web = current()?.web
                when {
                    web?.canGoBack() == true -> web.goBack()
                    tabs.size > 1 -> closeTab(active)
                    else -> finish()
                }
            }
        })
    }

    override fun onStart() {
        super.onStart()
        startCloudSyncListener()
    }

    override fun onStop() {
        syncListener?.remove()
        syncListener = null
        super.onStop()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun fg() = if (dark) Color.WHITE else Color.rgb(28, 31, 42)
    private fun bg() = if (dark) Color.rgb(17, 20, 31) else Color.rgb(244, 247, 252)
    private fun panel() = if (dark) Color.rgb(29, 34, 49) else Color.WHITE
    private fun accent() = Color.rgb(94, 108, 255)
    private fun rounded(color: Int, radius: Int, stroke: Int = Color.TRANSPARENT): GradientDrawable =
        GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat(); if (stroke != Color.TRANSPARENT) setStroke(dp(1), stroke) }

    private fun textButton(label: String, action: () -> Unit): TextView = TextView(this).apply {
        text = label; textSize = 18f; gravity = Gravity.CENTER; setTextColor(fg())
        setPadding(dp(9), dp(8), dp(9), dp(8)); setOnClickListener { action() }
        isFocusable = true
    }

    private fun buildUi() {
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg()) }
        toolbar = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(7), dp(10), dp(3)); setBackgroundColor(bg()) }
        val brand = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        brand.addView(TextView(this).apply {
            text = "MOHAMED  BROWSER"; textSize = 17f; setTextColor(fg()); typeface = Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(0, dp(42), 1f))
        brand.addView(textButton("＋") { addTab(HOME) })
        brand.addView(textButton("▢") { showTabs() })
        toolbar.addView(brand)

        val addressRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; background = rounded(panel(), 22, if (dark) Color.rgb(55, 62, 83) else Color.rgb(220, 225, 238))
        }
        address = EditText(this).apply {
            singleLine = true; textSize = 14f; setTextColor(fg()); setHintTextColor(Color.GRAY)
            hint = "ابحث أو اكتب عنوان الموقع"; setPadding(dp(13), 0, dp(8), 0)
            imeOptions = EditorInfo.IME_ACTION_GO; setBackgroundColor(Color.TRANSPARENT)
            setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_GO || action == EditorInfo.IME_ACTION_DONE) { navigate(text.toString()); true } else false
            }
        }
        addressRow.addView(address, LinearLayout.LayoutParams(0, dp(46), 1f))
        addressRow.addView(textButton("↻") { current()?.web?.reload() })
        toolbar.addView(addressRow)
        tabStrip = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        tabRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tabStrip.addView(tabRow); toolbar.addView(tabStrip)
        root.addView(toolbar)

        webHolder = FrameLayout(this).apply { setBackgroundColor(Color.WHITE) }
        root.addView(webHolder, LinearLayout.LayoutParams(-1, 0, 1f))
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progress = 0; progressTintList = android.content.res.ColorStateList.valueOf(accent())
            indeterminateTintList = android.content.res.ColorStateList.valueOf(accent())
        }
        webHolder.addView(progress, FrameLayout.LayoutParams(-1, dp(3), Gravity.TOP))
        floatingDownloads = TextView(this).apply {
            text = "↓"; textSize = 22f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            background = rounded(accent(), 28); elevation = dp(8).toFloat(); setOnClickListener { showDownloads() }
            contentDescription = "التنزيلات"
        }
        webHolder.addView(floatingDownloads, FrameLayout.LayoutParams(dp(50), dp(50), Gravity.END or Gravity.BOTTOM).apply { setMargins(0, 0, dp(16), dp(18)) })

        bottom = LinearLayout(this).apply { gravity = Gravity.CENTER; setBackgroundColor(panel()) }
        val actions = listOf("‹", "›", "⌂", "★", "↓", "⋮")
        actions.forEachIndexed { index, s -> bottom.addView(textButton(s) {
            when (index) {
                0 -> current()?.web?.let { if (it.canGoBack()) it.goBack() }
                1 -> current()?.web?.let { if (it.canGoForward()) it.goForward() }
                2 -> navigate(HOME)
                3 -> saveBookmark()
                4 -> showDownloads()
                5 -> showMenu()
            }
        }, LinearLayout.LayoutParams(0, dp(52), 1f)) }
        root.addView(bottom); setContentView(root)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(incognito: Boolean = false, desktop: Boolean = desktopDefault): WebView {
        val web = WebView(this)
        if (incognito) {
            check(WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                "إصدار Android System WebView لا يدعم عزل ملفات الارتباط. حدّث Android System WebView من متجر Play."
            }
            // Must be set before touching settings, loading a page, or attaching the view.
            WebViewCompat.setProfile(web, PRIVATE_PROFILE)
        }
        return web.apply {
            setBackgroundColor(Color.WHITE)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = !incognito
            settings.loadsImagesAutomatically = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(false)
            settings.allowFileAccess = false
            settings.allowContentAccess = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.cacheMode = if (incognito) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT
            settings.userAgentString = if (desktop) DESKTOP_UA else MOBILE_UA
            settings.setGeolocationEnabled(false)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val uri = request.url
                    if (uri.scheme == "http" || uri.scheme == "https") return false
                    return try { startActivity(Intent(Intent.ACTION_VIEW, uri)); true } catch (_: Exception) { true }
                }
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                    if (adBlock && isAdHost(request.url.host ?: ""))
                        return WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), null)
                    return super.shouldInterceptRequest(view, request)
                }
                override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                    runOnUiThread { if (tabs.getOrNull(active)?.web === view) address.setText(url ?: "") }
                }
                override fun onPageFinished(view: WebView, url: String?) {
                    val tab = tabs.firstOrNull { it.web === view } ?: return
                    tab.url = url ?: tab.url; tab.title = view.title?.take(55) ?: "صفحة"
                    if (!tab.incognito && tab.url.startsWith("http")) addHistory(tab.title, tab.url)
                    runOnUiThread { if (tabs.getOrNull(active)?.web === view) address.setText(tab.url); refreshTabs() }
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    if (tabs.getOrNull(active)?.web === view) {
                        progress?.visibility = if (newProgress >= 100) View.GONE else View.VISIBLE
                        progress?.progress = newProgress
                    }
                }
                override fun onReceivedTitle(view: WebView?, title: String?) {
                    val tab = tabs.firstOrNull { it.web === view } ?: return
                    tab.title = title?.take(55) ?: "صفحة"; runOnUiThread { refreshTabs() }
                }
                override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message?): Boolean {
                    if (!isUserGesture) return false
                    val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                    val newTab = try { createWebView(incognito, desktop) } catch (_: Exception) { return false }
                    addTabWithView(newTab, "about:blank", incognito, desktop)
                    transport.webView = newTab; resultMsg.sendToTarget(); return true
                }
                override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                    AlertDialog.Builder(this@MainActivity).setMessage(message ?: "").setPositiveButton("حسنًا") { _, _ -> result?.confirm() }.setOnCancelListener { result?.cancel() }.show(); return true
                }
                override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                    AlertDialog.Builder(this@MainActivity).setMessage(message ?: "").setPositiveButton("موافق") { _, _ -> result?.confirm() }.setNegativeButton("إلغاء") { _, _ -> result?.cancel() }.show(); return true
                }
            }
            setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                download(url, userAgent, contentDisposition, mimeType, this.url, this)
            }
            setOnLongClickListener { handleLongPress(this) }
        }
    }

    private fun isAdHost(host: String): Boolean = blockedHosts.any { host == it || host.endsWith(".$it") } || host.startsWith("ad.") || host.startsWith("ads.")
    private fun current(): BrowserTab? = tabs.getOrNull(active)
    private fun addTab(url: String, incognito: Boolean = false) {
        try {
            addTabWithView(createWebView(incognito), url, incognito, desktopDefault)
        } catch (e: Exception) {
            toast(e.message ?: "تعذر فتح التبويب")
        }
    }
    private fun addTabWithView(web: WebView, url: String, incognito: Boolean = false, desktop: Boolean = false) {
        tabs.add(BrowserTab(web, incognito = incognito, desktop = desktop)); active = tabs.lastIndex
        webHolder.removeAllViews(); webHolder.addView(web, FrameLayout.LayoutParams(-1, -1));
        progress?.let { if (it.parent == null) webHolder.addView(it, FrameLayout.LayoutParams(-1, dp(3), Gravity.TOP)) }
        floatingDownloads?.let { if (it.parent == null) webHolder.addView(it, FrameLayout.LayoutParams(dp(50), dp(50), Gravity.END or Gravity.BOTTOM).apply { setMargins(0, 0, dp(16), dp(18)) }) }
        web.loadUrl(url); address.setText(url); refreshTabs()
    }
    private fun switchTab(index: Int) {
        if (index !in tabs.indices) return
        active = index; webHolder.removeAllViews(); webHolder.addView(tabs[index].web, FrameLayout.LayoutParams(-1, -1))
        progress?.let { webHolder.addView(it, FrameLayout.LayoutParams(-1, dp(3), Gravity.TOP)) }
        floatingDownloads?.let { webHolder.addView(it, FrameLayout.LayoutParams(dp(50), dp(50), Gravity.END or Gravity.BOTTOM).apply { setMargins(0, 0, dp(16), dp(18)) }) }
        address.setText(tabs[index].url); refreshTabs()
    }
    private fun closeTab(index: Int) {
        if (index !in tabs.indices) return
        if (tabs.size == 1 && !tabs[index].incognito) { tabs[index].web.loadUrl(HOME); return }
        val tab = tabs.removeAt(index); tab.web.stopLoading()
        if (tab.incognito) { tab.web.stopLoading(); tab.web.clearHistory(); tab.web.clearCache(true); tab.web.clearFormData() }
        tab.web.destroy()
        if (tab.incognito && tabs.none { it.incognito }) clearPrivateProfileData()
        if (tabs.isEmpty()) addTab(HOME) else { active = index.coerceAtMost(tabs.lastIndex); switchTab(active) }
        syncToCloudIfEnabled()
    }
    private fun refreshTabs() {
        if (!::tabRow.isInitialized) return
        tabRow.removeAllViews()
        tabs.forEachIndexed { i, tab ->
            val chip = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; background = rounded(if (i == active) accent() else panel(), 16)
                setPadding(dp(10), dp(2), dp(4), dp(2))
            }
            chip.addView(TextView(this).apply { text = (if (tab.incognito) "◉ " else "") + tab.title.take(15); setTextColor(Color.WHITE); textSize = 12f; setOnClickListener { switchTab(i) } })
            chip.addView(TextView(this).apply { text = " × "; setTextColor(Color.WHITE); setOnClickListener { closeTab(i) } })
            tabRow.addView(chip, LinearLayout.LayoutParams(-2, dp(34)).apply { setMargins(dp(3), dp(4), dp(3), dp(4)) })
        }
    }
    private fun navigate(raw: String) {
        val value = raw.trim(); if (value.isEmpty()) return
        val url = when {
            value.startsWith("https://") || value.startsWith("http://") -> value
            value.contains(".") && !value.contains(" ") -> "https://$value"
            else -> "https://www.google.com/search?q=" + URLEncoder.encode(value, "UTF-8")
        }
        current()?.web?.loadUrl(url)
    }
    private fun addHistory(title: String, url: String) {
        if (!url.startsWith("http")) return
        val old = JSONArray(prefs.getString("history", "[]")); val next = JSONArray()
        next.put(JSONObject().put("title", title).put("url", url).put("time", System.currentTimeMillis()))
        for (i in 0 until minOf(old.length(), 499)) { val item = old.optJSONObject(i) ?: continue; if (item.optString("url") != url) next.put(item) }
        prefs.edit().putString("history", next.toString()).apply()
        syncToCloudIfEnabled()
    }
    private fun saveBookmark() {
        val tab = current() ?: return
        if (tab.incognito) { toast("لا تُحفظ المفضلة من التصفح الخفي"); return }
        val arr = JSONArray(prefs.getString("bookmarks", "[]"))
        for (i in 0 until arr.length()) if (arr.optJSONObject(i)?.optString("url") == tab.url) { toast("الموقع موجود بالفعل في المفضلة"); return }
        arr.put(JSONObject().put("title", tab.title).put("url", tab.url)); prefs.edit().putString("bookmarks", arr.toString()).apply(); syncToCloudIfEnabled(); toast("تمت الإضافة للمفضلة")
    }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun download(url: String, userAgent: String, disposition: String, mime: String, referer: String?, sourceWebView: WebView? = null) {
        try {
            val uri = Uri.parse(url)
            if (uri.scheme != "http" && uri.scheme != "https") { toast("نوع رابط التنزيل غير مدعوم"); return }
            val fileName = URLUtil.guessFileName(url, disposition, mime)
            val request = DownloadManager.Request(uri).setTitle(fileName).setDescription("MOHAMED BROWSER")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
                .setAllowedOverMetered(true).setAllowedOverRoaming(false)
            if (userAgent.isNotBlank()) request.addRequestHeader("User-Agent", userAgent)
            if (!referer.isNullOrBlank()) request.addRequestHeader("Referer", referer)
            val sourceCookies = try {
                if (sourceWebView != null && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE))
                    WebViewCompat.getProfile(sourceWebView).cookieManager.getCookie(url)
                else CookieManager.getInstance().getCookie(url)
            } catch (_: Exception) { null }
            sourceCookies?.takeIf { it.isNotBlank() }?.let { request.addRequestHeader("Cookie", it) }
            if (sourceWebView != null && tabs.firstOrNull { it.web === sourceWebView }?.incognito == true)
                toast("تنبيه: الملف الذي تنزّله سيبقى في مجلد التنزيلات بعد إغلاق التصفح الخفي")
            (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
            toast("بدأ تنزيل: $fileName")
        } catch (e: Exception) { Toast.makeText(this, "تعذر بدء التنزيل: ${e.localizedMessage}", Toast.LENGTH_LONG).show() }
    }

    private fun handleLongPress(web: WebView): Boolean {
        val hit = web.hitTestResult ?: return false
        val extra = hit.extra ?: return false
        val options = when (hit.type) {
            WebView.HitTestResult.SRC_ANCHOR_TYPE, WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> arrayOf("فتح في علامة تبويب جديدة", "نسخ الرابط", "مشاركة الرابط")
            WebView.HitTestResult.IMAGE_TYPE -> arrayOf("فتح الصورة", "تنزيل الصورة", "نسخ رابط الصورة", "مشاركة رابط الصورة")
            else -> return false
        }
        AlertDialog.Builder(this).setItems(options) { _, which ->
            when (hit.type) {
                WebView.HitTestResult.SRC_ANCHOR_TYPE, WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> when (which) {
                    0 -> addTab(extra)
                    1 -> copyText(extra)
                    2 -> shareText(extra)
                }
                WebView.HitTestResult.IMAGE_TYPE -> when (which) {
                    0 -> addTab(extra)
                    1 -> download(extra, web.settings.userAgentString, "", "image/*", web.url, web)
                    2 -> copyText(extra)
                    3 -> shareText(extra)
                }
            }
        }.show()
        return true
    }
    private fun copyText(value: String) { (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("رابط", value)); toast("تم نسخ الرابط") }
    private fun shareText(value: String) { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, value), "مشاركة الرابط")) }

    private fun showTabs() {
        val labels = tabs.mapIndexed { i, t -> "${i + 1}. ${if (t.incognito) "خفي · " else ""}${t.title}" }.toTypedArray()
        AlertDialog.Builder(this).setTitle("علامات التبويب (${tabs.size})").setItems(labels) { _, which -> switchTab(which) }
            .setPositiveButton("تبويب جديد") { _, _ -> addTab(HOME) }
            .setNeutralButton("تبويب خفي") { _, _ -> addTab(HOME, true) }.setNegativeButton("إغلاق الكل") { _, _ ->
                val hadPrivateTabs = tabs.any { it.incognito }
                tabs.toList().forEach { it.web.stopLoading(); it.web.destroy() }; tabs.clear()
                if (hadPrivateTabs) clearPrivateProfileData()
                addTab(HOME)
            }.show()
    }
    private fun showMenu() {
        val tab = current()
        val items = arrayOf(
            "المفضلة", "سجل التصفح", "التنزيلات", "حفظ الصفحة دون إنترنت", "الوضع الليلي / النهاري",
            "حاجب الإعلانات: ${if (adBlock) "مفعّل" else "متوقف"}", "عرض سطح المكتب: ${if (tab?.desktop == true) "مفعّل" else "متوقف"}",
            "وضع القراءة", "فتح تبويب خفي", "مسح سجل التصفح", "مسح بيانات المواقع", accountMenuLabel(), "استعادة التبويبات المتزامنة", "إعدادات المتصفح"
        )
        AlertDialog.Builder(this).setTitle("القائمة الرئيسية").setItems(items) { _, which -> when (which) {
            0 -> showSaved("bookmarks", "المفضلة")
            1 -> showSaved("history", "سجل التصفح")
            2 -> showDownloads()
            3 -> savePage()
            4 -> { dark = !dark; prefs.edit().putBoolean("dark", dark).apply(); syncToCloudIfEnabled(); recreate() }
            5 -> { adBlock = !adBlock; prefs.edit().putBoolean("adblock", adBlock).apply(); toast("تم تحديث حاجب الإعلانات"); current()?.web?.reload() }
            6 -> toggleDesktop()
            7 -> readerMode()
            8 -> addTab(HOME, true)
            9 -> { prefs.edit().putString("history", "[]").apply(); syncToCloudIfEnabled(); toast("تم مسح سجل التصفح") }
            10 -> clearSiteData()
            11 -> handleAccountAction()
            12 -> restoreCloudTabs()
            13 -> showSettings()
        } }.show()
    }
    private fun toggleDesktop() {
        val tab = current() ?: return; tab.desktop = !tab.desktop
        tab.web.settings.userAgentString = if (tab.desktop) DESKTOP_UA else MOBILE_UA
        tab.web.settings.useWideViewPort = tab.desktop; tab.web.settings.loadWithOverviewMode = tab.desktop
        tab.web.reload(); toast(if (tab.desktop) "تم تفعيل عرض سطح المكتب" else "تم الرجوع لعرض الهاتف")
    }
    private fun readerMode() {
        current()?.web?.evaluateJavascript("(function(){var s=document.body.innerText;document.body.innerHTML='<meta name=viewport content=width=device-width,initial-scale=1><article style=\"max-width:760px;margin:30px auto;padding:24px;font:20px/1.9 sans-serif;color:#222;background:#fff;white-space:pre-wrap\"></article>';document.querySelector('article').textContent=s;document.documentElement.style.background='#fff';})()", null)
    }
    private fun clearSiteData() {
        AlertDialog.Builder(this).setTitle("مسح بيانات المواقع؟").setMessage("سيتم مسح الكوكيز وذاكرة التخزين المؤقت وبيانات المواقع، وقد تحتاج لتسجيل الدخول مرة أخرى.")
            .setNegativeButton("إلغاء", null).setPositiveButton("مسح") { _, _ ->
                CookieManager.getInstance().removeAllCookies(null); CookieManager.getInstance().flush(); WebStorage.getInstance().deleteAllData()
                clearPrivateProfileData()
                tabs.forEach { it.web.clearCache(true); it.web.clearFormData() }; toast("تم مسح بيانات المواقع")
            }.show()
    }
    private fun showSettings() {
        val labels = arrayOf("حاجب الإعلانات", "الوضع الليلي", "فتح التبويبات الجديدة بوضع سطح المكتب")
        val checks = booleanArrayOf(adBlock, dark, desktopDefault)
        AlertDialog.Builder(this).setTitle("إعدادات MOHAMED BROWSER").setMultiChoiceItems(labels, checks) { _, which, checked ->
            when (which) { 0 -> { adBlock = checked; prefs.edit().putBoolean("adblock", checked).apply() }; 1 -> { dark = checked; prefs.edit().putBoolean("dark", checked).apply() }; 2 -> { desktopDefault = checked; prefs.edit().putBoolean("desktop", checked).apply() } }
        }.setPositiveButton("حفظ") { _, _ -> syncToCloudIfEnabled(); recreate() }.setNegativeButton("إلغاء", null).show()
    }
    private fun showSaved(key: String, title: String) {
        val arr = JSONArray(prefs.getString(key, "[]"))
        if (arr.length() == 0) { AlertDialog.Builder(this).setTitle(title).setMessage("لا توجد عناصر حتى الآن").setPositiveButton("حسنًا", null).show(); return }
        val labels = Array(arr.length()) { i -> arr.optJSONObject(i)?.optString("title", "صفحة") ?: "صفحة" }
        AlertDialog.Builder(this).setTitle(title).setItems(labels) { _, which -> navigate(arr.optJSONObject(which)?.optString("url") ?: HOME) }
            .setNeutralButton("مسح الكل") { _, _ -> prefs.edit().putString(key, "[]").apply(); syncToCloudIfEnabled(); toast("تم المسح") }.setNegativeButton("إغلاق", null).show()
    }
    private fun showDownloads() {
        try { startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)) }
        catch (_: Exception) { toast("افتح مجلد Download من تطبيق الملفات") }
    }
    private fun savePage() {
        val tab = current() ?: return
        if (tab.incognito) { toast("لا يمكن حفظ صفحة من التصفح الخفي"); return }
        val name = "MohamedBrowser_${System.currentTimeMillis()}.mht"
        tab.web.saveWebArchive(getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)?.absolutePath + "/" + name, false) { path -> runOnUiThread { toast(if (path != null) "تم حفظ الصفحة في مستندات التطبيق" else "تعذر حفظ الصفحة") } }
    }
    private fun accountMenuLabel(): String {
        val user = if (isFirebaseConfigured()) FirebaseAuth.getInstance().currentUser else null
        return if (user == null) "تسجيل الدخول والمزامنة مع Google" else "حساب Google: ${user.displayName ?: user.email ?: "متصل"} · إدارة المزامنة"
    }

    private fun isFirebaseConfigured(): Boolean = try {
        FirebaseApp.getApps(this).isNotEmpty()
    } catch (_: Exception) { false }

    private fun handleAccountAction() {
        if (!isFirebaseConfigured()) {
            AlertDialog.Builder(this).setTitle("إعداد حساب Google")
                .setMessage("تم تجهيز تسجيل الدخول الآمن والمزامنة في الكود، لكن يلزم ربط مشروع Firebase الخاص بالتطبيق أولًا. أضف ملف google-services.json الذي سننزّله من Firebase إلى مجلد app. راجع ملف FIREBASE_SETUP_AR.md داخل المشروع.")
                .setPositiveButton("حسنًا", null).show()
            return
        }
        val auth = FirebaseAuth.getInstance()
        if (auth.currentUser == null) startGoogleSignIn() else showSyncAccountDialog()
    }

    private fun startGoogleSignIn() {
        val clientIdRes = resources.getIdentifier("default_web_client_id", "string", packageName)
        if (clientIdRes == 0) {
            toast("ملف Firebase غير مكتمل: default_web_client_id غير موجود")
            return
        }
        lifecycleScope.launch {
            try {
                val credentialManager = CredentialManager.create(this@MainActivity)
                val googleOption = GetGoogleIdOption.Builder()
                    .setFilterByAuthorizedAccounts(false)
                    .setServerClientId(getString(clientIdRes))
                    .setAutoSelectEnabled(false)
                    .build()
                val request = GetCredentialRequest.Builder()
                    .addCredentialOption(googleOption)
                    .build()
                val result = credentialManager.getCredential(this@MainActivity, request)
                val credential = result.credential
                if (credential is CustomCredential && credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val googleToken = GoogleIdTokenCredential.createFrom(credential.data)
                    val firebaseCredential = GoogleAuthProvider.getCredential(googleToken.idToken, null)
                    FirebaseAuth.getInstance().signInWithCredential(firebaseCredential)
                        .addOnSuccessListener {
                            toast("تم تسجيل الدخول بحساب Google")
                            askEnableCloudSync()
                        }
                        .addOnFailureListener { e -> toast("فشل تسجيل الدخول: ${e.localizedMessage}") }
                } else toast("نوع تسجيل الدخول غير مدعوم")
            } catch (e: GetCredentialException) {
                toast("لم يكتمل تسجيل الدخول: ${e.localizedMessage ?: "تم الإلغاء"}")
            } catch (e: Exception) {
                toast("تعذر تسجيل الدخول: ${e.localizedMessage}")
            }
        }
    }

    private fun askEnableCloudSync() {
        AlertDialog.Builder(this).setTitle("تفعيل المزامنة السحابية؟")
            .setMessage("عند التفعيل، ستتم مزامنة المفضلة وسجل التصفح وإعدادات المتصفح والتبويبات العادية مع حسابك. لن تتم مزامنة أي تبويب خفي. يمكنك إيقاف المزامنة لاحقًا.")
            .setNegativeButton("ليس الآن", null)
            .setPositiveButton("تفعيل المزامنة") { _, _ ->
                prefs.edit().putBoolean("cloud_sync_enabled", true).apply()
                syncFromCloudOrUpload()
                startCloudSyncListener()
            }.show()
    }

    private fun showSyncAccountDialog() {
        val user = FirebaseAuth.getInstance().currentUser ?: return
        val enabled = prefs.getBoolean("cloud_sync_enabled", false)
        val message = "الحساب: ${user.email ?: user.displayName ?: "Google"}\nالمزامنة: ${if (enabled) "مفعّلة" else "متوقفة"}"
        val builder = AlertDialog.Builder(this).setTitle("حساب MOHAMED BROWSER").setMessage(message)
        if (enabled) builder.setNeutralButton("مزامنة الآن") { _, _ -> syncToCloudIfEnabled(true) }
        else builder.setNeutralButton("تفعيل المزامنة") { _, _ -> prefs.edit().putBoolean("cloud_sync_enabled", true).apply(); syncFromCloudOrUpload(); startCloudSyncListener() }
        builder.setNegativeButton("إيقاف المزامنة") { _, _ -> prefs.edit().putBoolean("cloud_sync_enabled", false).apply(); syncListener?.remove(); syncListener = null; toast("تم إيقاف المزامنة على هذا الجهاز") }
            .setPositiveButton("تسجيل الخروج") { _, _ ->
                syncListener?.remove(); syncListener = null
                FirebaseAuth.getInstance().signOut()
                lifecycleScope.launch { try { CredentialManager.create(this@MainActivity).clearCredentialState(ClearCredentialStateRequest()) } catch (_: Exception) { } }
                prefs.edit().putBoolean("cloud_sync_enabled", false).apply()
                toast("تم تسجيل الخروج")
            }.show()
    }

    private fun cloudPayload(): Map<String, Any> {
        val normalTabs = JSONArray()
        tabs.filter { !it.incognito }.forEach { tab ->
            if (tab.url.startsWith("http")) normalTabs.put(JSONObject().put("title", tab.title).put("url", tab.url))
        }
        return mapOf(
            "bookmarks" to prefs.getString("bookmarks", "[]").orEmpty(),
            "history" to prefs.getString("history", "[]").orEmpty(),
            "settings" to mapOf("dark" to dark, "adblock" to adBlock, "desktop" to desktopDefault),
            "openTabs" to normalTabs.toString(),
            "updatedAt" to System.currentTimeMillis()
        )
    }

    private fun syncToCloudIfEnabled(showMessage: Boolean = false) {
        val user = if (isFirebaseConfigured()) FirebaseAuth.getInstance().currentUser else null
        if (user == null || !prefs.getBoolean("cloud_sync_enabled", false)) return
        FirebaseFirestore.getInstance().collection("browserUsers").document(user.uid)
            .set(cloudPayload(), SetOptions.merge())
            .addOnSuccessListener { if (showMessage) toast("اكتملت المزامنة") }
            .addOnFailureListener { e -> toast("تعذرت المزامنة: ${e.localizedMessage}") }
    }

    private fun startCloudSyncListener() {
        if (!isFirebaseConfigured() || !prefs.getBoolean("cloud_sync_enabled", false)) return
        val user = FirebaseAuth.getInstance().currentUser ?: return
        if (syncListener != null) return
        syncListener = FirebaseFirestore.getInstance().collection("browserUsers").document(user.uid)
            .addSnapshotListener { doc, error ->
                if (error != null || doc == null || !doc.exists()) return@addSnapshotListener
                val oldDark = dark
                val oldAdBlock = adBlock
                val oldDesktop = desktopDefault
                val editor = prefs.edit()
                doc.getString("bookmarks")?.let { editor.putString("bookmarks", it) }
                doc.getString("history")?.let { editor.putString("history", it) }
                doc.getString("openTabs")?.let { editor.putString("cloud_open_tabs", it) }
                val settings = doc.get("settings") as? Map<*, *>
                settings?.get("dark")?.let { editor.putBoolean("dark", it as Boolean) }
                settings?.get("adblock")?.let { editor.putBoolean("adblock", it as Boolean) }
                settings?.get("desktop")?.let { editor.putBoolean("desktop", it as Boolean) }
                editor.apply()
                dark = prefs.getBoolean("dark", dark)
                adBlock = prefs.getBoolean("adblock", adBlock)
                desktopDefault = prefs.getBoolean("desktop", desktopDefault)
                if (oldDark != dark || oldAdBlock != adBlock || oldDesktop != desktopDefault) {
                    runOnUiThread { if (!isFinishing) recreate() }
                }
            }
    }

    private fun syncFromCloudOrUpload() {
        val user = FirebaseAuth.getInstance().currentUser ?: return
        FirebaseFirestore.getInstance().collection("browserUsers").document(user.uid).get()
            .addOnSuccessListener { doc ->
                if (!doc.exists()) {
                    syncToCloudIfEnabled(true)
                    return@addOnSuccessListener
                }
                val editor = prefs.edit()
                (doc.getString("bookmarks"))?.let { editor.putString("bookmarks", it) }
                (doc.getString("history"))?.let { editor.putString("history", it) }
                val settings = doc.get("settings") as? Map<*, *>
                settings?.get("dark")?.let { editor.putBoolean("dark", it as Boolean) }
                settings?.get("adblock")?.let { editor.putBoolean("adblock", it as Boolean) }
                settings?.get("desktop")?.let { editor.putBoolean("desktop", it as Boolean) }
                doc.getString("openTabs")?.let { editor.putString("cloud_open_tabs", it) }
                editor.apply()
                dark = prefs.getBoolean("dark", dark)
                adBlock = prefs.getBoolean("adblock", adBlock)
                desktopDefault = prefs.getBoolean("desktop", desktopDefault)
                toast("تم استرجاع بياناتك من السحابة")
                recreate()
            }
            .addOnFailureListener { e -> toast("تعذر جلب بيانات المزامنة: ${e.localizedMessage}") }
    }


    private fun restoreCloudTabs() {
        if (!prefs.getBoolean("cloud_sync_enabled", false)) {
            toast("فعّل المزامنة أولًا من قائمة حساب Google")
            return
        }
        val saved = JSONArray(prefs.getString("cloud_open_tabs", "[]"))
        if (saved.length() == 0) { toast("لا توجد تبويبات محفوظة في السحابة"); return }
        val urls = ArrayList<String>()
        for (i in 0 until saved.length()) {
            val url = saved.optJSONObject(i)?.optString("url").orEmpty()
            if (url.startsWith("http")) urls.add(url)
        }
        if (urls.isEmpty()) { toast("لا توجد تبويبات صالحة للاستعادة"); return }
        urls.take(12).forEach { addTab(it) }
        toast("تمت استعادة ${minOf(urls.size, 12)} تبويب")
    }

    private fun clearStalePrivateSession() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) return
        try {
            val profile = ProfileStore.getInstance().getProfile(PRIVATE_PROFILE) ?: return
            profile.cookieManager.removeAllCookies(null)
            profile.cookieManager.flush()
            profile.webStorage.deleteAllData()
        } catch (_: Exception) { }
    }

    private fun clearPrivateProfileData() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) return
        try {
            val profile = ProfileStore.getInstance().getProfile(PRIVATE_PROFILE) ?: return
            profile.cookieManager.removeAllCookies(null)
            profile.cookieManager.flush()
            profile.webStorage.deleteAllData()
        } catch (_: Exception) { }
    }
}
