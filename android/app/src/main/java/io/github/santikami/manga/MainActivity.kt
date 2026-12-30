package io.github.santikami.manga

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.text.InputType
import android.text.TextUtils
import android.util.Base64
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.Menu
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import kotlin.math.abs

private const val MAINTAIN_MS = 6 * 3600_000L
private const val MAX_IMAGE = 40 * 1024 * 1024
private const val FIRST_MARK = """{"Ruri Dragon – MangaDex":"https://mangadex.org/title/141609b6-cf86-4266-904c-6648f389cdc9/ruri-dragon?tab=chapters"}"""

class MainActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()  // AI
    private val io = Executors.newSingleThreadExecutor()      // โฆษณา อัปเดต
    internal val prefs by lazy { getSharedPreferences("app$space", MODE_PRIVATE) }
    internal val saved by lazy { Saved(this, space) }
    internal val ads by lazy { AdBlock(File(filesDir, "filters")) }
    internal lateinit var web: WebView
    internal lateinit var address: EditText
    internal lateinit var status: TextView
    internal lateinit var original: Button
    internal lateinit var load: Button
    internal lateinit var star: Button
    internal lateinit var offer: Button
    internal lateinit var percent: Button
    internal val modes = LinkedHashMap<String, Button>()
    private lateinit var modeRow: LinearLayout
    private lateinit var top: View
    private lateinit var bottom: View
    private lateinit var root: FrameLayout
    private var translator: Translator? = null  // ใช้จากเธรด AI เท่านั้น
    internal lateinit var model: Model
    private var downloading = false
    internal var showing = true
    private var full = false
    private var video: Pair<View, WebChromeClient.CustomViewCallback>? = null
    private val hostModes = HashMap<String, String>(); private var host = ""
    private val zooms = HashMap<String, Float>(); private var base = 0f; private var settling = false  // base = สเกลที่หน้าเว็บกว้างพอดีจอ นับเป็น 100%
    private var newer: Update? = null; private var maintained = 0L; private var updating = false
    // งานที่ค้างอยู่ใช้ได้ต่อเมื่อยังเป็นหน้าเดิม รอบเดิม และโหมดยังต้องการ
    @Volatile internal var mode = "off"
    @Volatile private var token = ""
    @Volatile private var epoch = 0
    internal var jobs = 0
    private var ahead = false  // งานที่ทำอยู่เป็นภาพที่ยังไม่เห็นในจอ
    private var asked = 0L  // เวลาที่ถามหน้าเว็บแล้วยังไม่ตอบ
    private val poller = object : Runnable { override fun run() { poll(); maintain(); ui.postDelayed(this, 250) } }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun box(color: Int) = GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor(color) }

    private fun button(label: String, about: String, color: Int = GRAY, tap: () -> Unit) = Button(this).apply {
        text = label; contentDescription = about; isAllCaps = false; setTextColor(Color.WHITE); textSize = 15f; minWidth = 0; minimumWidth = 0; setSingleLine()
        background = box(color); setPadding(dp(8), 0, dp(8), 0); stateListAnimator = null; setOnClickListener { tap() }
    }
    private fun row(vararg views: Pair<View, Int>) = LinearLayout(this).apply {  // ความกว้าง dp; 0 = ที่เหลือ
        gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), 0, dp(4), 0)
        for ((v, w) in views) addView(v, LinearLayout.LayoutParams(if (w > 0) dp(w) else w, dp(42), if (w == 0) 1f else 0f).apply { setMargins(dp(3), dp(5), dp(3), dp(5)) })
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.statusBarColor = DARK; window.navigationBarColor = DARK
        model = Model.chosen(this)
        address = EditText(this).apply {
            setSingleLine(); inputType = InputType.TYPE_TEXT_VARIATION_URI; imeOptions = EditorInfo.IME_ACTION_GO
            hint = "พิมพ์ที่อยู่เว็บหรือคำค้น"; textSize = 15f; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY); setSelectAllOnFocus(true)
            background = box(FIELD); setPadding(dp(12), 0, dp(12), 0)
            setOnEditorActionListener { _, id, e -> if (id == EditorInfo.IME_ACTION_GO || e?.action == KeyEvent.ACTION_DOWN) open(text.toString()); true }
        }
        status = TextView(this).apply { setTextColor(Color.LTGRAY); textSize = 13f; maxLines = 2; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), 0, 0, 0) }
        original = button("ต้นฉบับ", "สลับดูต้นฉบับกับคำแปล") { show(!showing) }
        percent = button("100%", "กลับเป็น 100%") { zoom(0) }.apply { textSize = 13f; setPadding(0, 0, 0, 0) }
        star = button("☆", "บันทึกหรือลบหน้านี้") { toggleMark() }
        load = button("", "โหลดโมเดล", RED) { download() }
        offer = button("", "", RED) {}.apply { visibility = View.GONE }
        modes["images"] = button("แปลรูป", "แปลข้อความในภาพ") { choose("images") }
        modes["page"] = button("แปลทั้งหน้า", "แปลข้อความบนหน้าเว็บ") { choose("page") }
        modes["both"] = button("ข้อความ+รูป", "แปลข้อความบนหน้าเว็บและในภาพ") { choose("both") }
        modeRow = row(*modes.values.map { it to 0 }.toTypedArray())
        lateinit var more: Button; more = button("⋮", "เมนู") { menu(more) }
        top = row(button("‹", "ย้อนกลับ") { if (web.canGoBack()) web.goBack() } to 40, address to 0, star to 42, more to 40)
        bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(row(status to 0, original to 78, button("−", "ย่อ") { zoom(-1) } to 38, percent to 50, button("+", "ขยาย") { zoom(1) } to 38))
            addView(row(offer to 0)); addView(modeRow); addView(row(load to 0))
        }
        web = browser()
        root = FrameLayout(this).apply {
            setBackgroundColor(DARK)
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(this@MainActivity.top); addView(web, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)); addView(this@MainActivity.bottom)
            })
        }
        setContentView(root)
        ServiceWorkerController.getInstance().setServiceWorkerClient(object : ServiceWorkerClient() {
            override fun shouldInterceptRequest(request: WebResourceRequest) = ads.intercept(request)
        })
        hideOffer(); ready()
        KeepAlive.onFree = { epoch++; js("redo()"); worker.execute { translator?.close() } }
        val days = prefs.getInt("keep_days", 30)
        if (days > 0) worker.execute { saved.forget(System.currentTimeMillis() - days * 86400_000L) }
        val last = prefs.getString("url", null)
        if (state == null || web.restoreState(state) == null || web.url?.startsWith("http") != true) if (last != null) web.loadUrl(last) else home()
    }

    // ---- เบราว์เซอร์ ----
    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    private fun browser(): WebView = WebView(this).apply {
        settings.apply {
            javaScriptEnabled = true; domStorageEnabled = true; useWideViewPort = true; loadWithOverviewMode = true
            builtInZoomControls = true; displayZoomControls = false; allowFileAccess = false; allowContentAccess = false
            setSupportMultipleWindows(true)
        }
        setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_DOWN) settling = false; false }
        webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, result: Message): Boolean {
                if (!isUserGesture) return false
                // หน้าต่างชั่วคราวเพื่ออ่านปลายทางเท่านั้น
                val probe = WebView(this@MainActivity); var done = false
                fun take(url: String) { if (!done) { done = true; popup(url); ui.post { probe.destroy() } } }
                probe.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean { take(r.url.toString()); return true }
                    override fun onPageStarted(v: WebView, url: String, icon: Bitmap?) { if (url.startsWith("http")) { v.stopLoading(); take(url) } }
                }
                (result.obj as WebView.WebViewTransport).webView = probe; result.sendToTarget()
                return true
            }
            override fun onReceivedTitle(view: WebView, title: String?) { showStar() }
            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (video != null) { callback.onCustomViewHidden(); return }
                video = view to callback; view.setBackgroundColor(Color.BLACK); root.addView(view, FrameLayout.LayoutParams(-1, -1)); bars()
            }
            override fun onHideCustomView() { video?.let { root.removeView(it.first) }; video = null; bars() }
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.url.scheme !in listOf("http", "https")
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) = ads.intercept(request)
            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) { token = ""; ads.page = url; hideOffer() }
            override fun onPageFinished(view: WebView, url: String) {
                zooms[host]?.let { if (it > 1.01f) { settling = true; zoomTo(it) } }
            }
            override fun onScaleChanged(view: WebView, old: Float, new: Float) = showZoom(new)
            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) = moved(url)

            // หน่วยความจำไม่พอ ระบบปิดตัวแสดงหน้าเว็บได้ ถ้าไม่จัดการแอพจะปิดไปด้วย
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                Log.w("manga", "renderer gone, crash=${detail.didCrash()}")
                (view.parent as ViewGroup).let { p -> val at = p.indexOfChild(view); val lp = view.layoutParams; p.removeView(view); view.destroy(); web = browser(); p.addView(web, at, lp) }
                token = ""; asked = 0; prefs.getString("url", null)?.let { web.loadUrl(it) } ?: home()
                status.text = "หน่วยความจำไม่พอ โหลดหน้าเว็บใหม่แล้ว"
                return true
            }
        }
    }

    private fun isWeb(url: String?) = url != null && url.startsWith("http")

    internal fun moved(url: String) {
        val real = isWeb(url)
        if (!address.hasFocus()) address.setText(if (real) url else "")
        if (real) prefs.edit().putString("url", url).apply() else prefs.edit().remove("url").apply()
        if (real) ads.page = url
        showStar()
        val u = Uri.parse(url); val now = if (real) u.host.orEmpty() else ""
        if (now != host) {  // แต่ละเว็บจำโหมดของตัวเอง เว็บใหม่เริ่มที่ยังไม่แปล
            host = now; setMode(hostModes[host] ?: "off")
            if (model.ready(this)) status.text = if (real && mode == "off") "เลือกโหมดแปลเมื่อพร้อม" else ""
        }
        if (Regex("(www\\.)?google\\.[a-z.]+").matches(host) && u.path.orEmpty().startsWith("/sorry/")) {
            val words = u.getQueryParameter("continue")?.let { Uri.parse(it).getQueryParameter("q") }?.trim()
            if (!words.isNullOrEmpty()) { status.text = "Google ขอให้ยืนยันว่าเป็นคน ถ้าไม่ผ่านให้ค้นต่อใน DuckDuckGo"; offer("ค้นคำนี้ใน DuckDuckGo") { web.loadUrl(search(words)) } }
        }
    }

    private fun search(words: String) = "https://duckduckgo.com/?q=" + Uri.encode(words)

    internal fun open(text: String) {
        val t = text.trim(); if (t.isEmpty()) return
        address.clearFocus(); getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(address.windowToken, 0); web.requestFocus()
        web.loadUrl(when {
            t.startsWith("http://") || t.startsWith("https://") -> t
            ' ' !in t && '.' in t -> "https://$t"
            else -> search(t)
        })
    }

    /** ลิงก์ในเว็บเดียวกันเปิดต่อในหน้าเดิม ป๊อปอัปข้ามเว็บต้องกดยืนยัน */
    private fun popup(url: String) {
        if (!isWeb(url)) return
        val to = Uri.parse(url).host.orEmpty()
        when {
            to == host -> web.loadUrl(url)
            ads.matches(url, AdFilter.POPUP or AdFilter.FRAME) -> ads.blocked.incrementAndGet()
            else -> offer("เปิดลิงก์ไป $to") { web.loadUrl(url) }
        }
    }

    private fun offer(text: String, tap: () -> Unit) {
        offer.text = text; offer.visibility = View.VISIBLE; (offer.parent as View).visibility = View.VISIBLE
        offer.setOnClickListener { hideOffer(); tap() }
    }
    private fun hideOffer() { offer.visibility = View.GONE; (offer.parent as View).visibility = View.GONE }

    internal fun home() {
        val links = marks().let { m -> m.keys().asSequence().map { it to m.getString(it) }.filter { isWeb(it.second) }.joinToString("") { (n, u) -> "<a href=\"${TextUtils.htmlEncode(u)}\">${TextUtils.htmlEncode(n)}</a>" } }
        web.loadDataWithBaseURL(null, """<!doctype html><meta charset=utf-8><meta name=viewport content="width=device-width"><title>หน้าแรก</title><style>
body{font:17px/1.7 sans-serif;margin:6vh auto;max-width:620px;padding:0 20px;color:#eee;background:#1d1c1a}h1{font-size:25px;margin:0 0 4px}
a{display:block;padding:12px 16px;margin:8px 0;border:1px solid #45413b;border-radius:6px;color:#ff9b78;text-decoration:none;background:#282623;overflow-wrap:anywhere}
dt{font-weight:600;margin-top:10px}dd{margin:0;color:#b5afa5}</style><h1>อยากอ่านอะไรดี</h1><p>พิมพ์ที่อยู่เว็บหรือคำค้นที่ช่องด้านบน กดดาวเพื่อบันทึกหน้าที่เปิดอยู่ แล้วจะขึ้นที่นี่</p>$links
<dl><dt>แปลรูป</dt><dd>สำหรับมังงะ แปลบทพูดแล้ววางทับบนภาพ</dd><dt>แปลทั้งหน้า</dt><dd>สำหรับเอกสารและบทความภาษาอื่น</dd><dt>ข้อความ+รูป</dt><dd>แปลทั้งตัวหนังสือบนเว็บและในภาพพร้อมกัน</dd></dl>""", "text/html", "utf-8", null)
    }

    // ---- ซูม ----
    internal fun zoom(step: Int) {
        @Suppress("DEPRECATION") val now = web.scale; if (base <= 0f) base = now
        val to = if (step == 0) 1f else (now / base * if (step > 0) 1.25f else 0.8f).coerceIn(1f, 5f)
        zooms[host] = to; settling = true; zoomTo(to)
    }
    /** หน้าที่เพิ่งโหลดอาจไม่รับคำสั่งซูม หรือคืนเป็นขนาดเดิมทีหลัง จึงเช็กซ้ำจนกว่าผู้ใช้จะแตะจอ */
    private fun zoomTo(to: Float, tries: Int = 6) {
        @Suppress("DEPRECATION") val now = web.scale
        if (!settling || now <= 0 || base <= 0 || zooms[host] != to) return
        if (abs(now / base - to) > 0.01f) web.zoomBy((to * base / now).coerceIn(0.02f, 90f))
        if (tries > 0) ui.postDelayed({ zoomTo(to, tries - 1) }, 300)
    }
    private fun showZoom(scale: Float) { if (base > 0) "${Math.round(scale / base * 100)}%".let { if (percent.text != it) percent.text = it } }

    // ---- บันทึกหน้า ----
    internal fun marks() = JSONObject(prefs.getString("bookmarks", null) ?: FIRST_MARK)
    private fun markOf(url: String?) = marks().let { m -> m.keys().asSequence().find { m.getString(it) == url } }
    private fun showStar() { star.text = if (markOf(web.url) != null) "★" else "☆" }
    internal fun toggleMark() {
        val url = web.url; if (!isWeb(url)) return
        val m = marks(); val old = markOf(url)
        if (old != null) { m.remove(old); status.text = "ลบออกแล้ว: $old" } else {
            val first = web.title?.trim().orEmpty().ifEmpty { host }; var name = first; var n = 2
            while (m.has(name)) name = "$first (${n++})"  // คนละหน้าแต่ชื่อซ้ำกัน
            m.put(name, url); status.text = "บันทึกแล้ว: $name"
        }
        prefs.edit().putString("bookmarks", m.toString()).apply(); showStar()
    }
    private fun listMarks() {
        val m = marks(); val names = m.keys().asSequence().toList()
        AlertDialog.Builder(this).setTitle(if (names.isEmpty()) "ยังไม่มีหน้าที่บันทึกไว้" else "ที่บันทึกไว้").setItems(names.toTypedArray()) { _, i -> web.loadUrl(m.getString(names[i])) }.show()
    }

    // ---- ข้อมูลเรื่อง ----
    internal fun allSeries() = JSONObject(prefs.getString("series", null) ?: "{}")
    /** (คีย์ของประวัติบทพูด, ข้อมูลเรื่อง) ของหน้าที่เปิดอยู่ */
    internal fun series(): Pair<String, String> {
        val title = web.title.orEmpty().lowercase(); val all = allSeries()
        return all.keys().asSequence().sortedByDescending { it.length }.find { it.lowercase() in title }?.let { it to all.getString(it) } ?: (host to "")
    }
    internal fun saveSeries(name: String, notes: String) {
        if (name.isBlank()) return
        val all = allSeries(); if (notes.isBlank()) all.remove(name.trim()) else all.put(name.trim(), notes.trim())
        prefs.edit().putString("series", all.toString()).apply(); redo()
    }
    private fun editSeries() {
        val all = allSeries(); var name = series().first
        if (!all.has(name)) name = web.title.orEmpty().split(Regex("\\s+[-–—|]\\s+")).map { it.trim() }  // ตัดชื่อเว็บและเลขตอนออก
            .lastOrNull { it.isNotEmpty() && it.lowercase().replace(" ", "") !in host && !Regex("^(vol|ch|chapter|page|\\d)", RegexOption.IGNORE_CASE).containsMatchIn(it) }.orEmpty()
        val title = AutoCompleteTextView(this).apply { setSingleLine(); setText(name); hint = "ชื่อเรื่อง (ต้องตรงกับในชื่อหน้าเว็บ)"; threshold = 1 }
        val notes = EditText(this).apply { setText(all.optString(name)); minLines = 5; maxLines = 9; gravity = Gravity.TOP; textSize = 15f; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            hint = "ตัวละคร ความสัมพันธ์ สรรพนาม เช่น\nรูริ: เด็กสาว ม.ปลาย แทนตัวเองว่า หนู เวลาคุยกับแม่\n(ลบให้ว่างเพื่อลบเรื่องนี้)" }
        title.setAdapter(ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, all.keys().asSequence().toList()))
        title.setOnItemClickListener { _, _, _, _ -> notes.setText(all.optString(title.text.toString())) }
        AlertDialog.Builder(this).setTitle("ข้อมูลเรื่อง").setView(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0); addView(title); addView(notes) })
            .setPositiveButton("บันทึก") { _, _ -> saveSeries(title.text.toString(), notes.text.toString()) }.setNegativeButton("ยกเลิก", null).show()
    }

    // ---- เมนู ----
    private fun menu(at: View) = PopupMenu(this, at).apply {
        fun Menu.on(text: String, checked: Boolean? = null, tap: () -> Unit) = add(text).apply { if (checked != null) { isCheckable = true; isChecked = checked }; setOnMenuItemClickListener { tap(); true } }
        newer?.let { u -> menu.on("อัปเดตเป็น ${u.version}") { update(u) } }
        menu.on("ไปหน้า ›") { if (web.canGoForward()) web.goForward() }
        menu.on("โหลดใหม่") { web.reload() }
        menu.on("หน้าแรก") { home() }
        menu.on("ที่บันทึกไว้…") { listMarks() }
        menu.on("ข้อมูลเรื่อง…") { editSeries() }
        menu.on("เต็มจอ") { full = true; bars() }
        menu.on("บล็อกโฆษณา (${ads.blocked.get()})", ads.enabled) { ads.enabled = !ads.enabled; web.reload() }
        menu.addSubMenu("AI: ${model.label}").apply { for (m in Model.entries) on("${m.label} – ${m.about}", m == model) { use(m) } }
        menu.addSubMenu("คำแปลที่เก็บไว้").apply {
            val now = prefs.getInt("keep_days", 30)
            for ((text, n) in listOf("7 วัน" to 7, "30 วัน" to 30, "1 ปี" to 365, "ตลอด" to 0)) on("เก็บ $text", now == n) {
                prefs.edit().putInt("keep_days", n).apply(); status.text = if (n > 0) "จะลบคำแปลที่เก่ากว่า $text ทุกครั้งที่เปิดแอพ" else "จะเก็บคำแปลไว้ตลอด"
            }
            on("ล้างทั้งหมด…") {
                AlertDialog.Builder(this@MainActivity).setTitle("ล้างคำแปลที่เก็บไว้").setMessage("ครั้งหน้าที่เปิดอ่าน AI จะต้องแปลใหม่ ข้อมูลเรื่องที่คุณเขียนไว้จะไม่ถูกลบ")
                    .setPositiveButton("ล้าง") { _, _ -> clear() }.setNegativeButton("ยกเลิก", null).show()
            }
        }
        menu.add("เวอร์ชัน ${version()}").isEnabled = false
        show()
    }
    internal fun clear() { worker.execute { saved.forget(System.currentTimeMillis() + 1000); ui.post { status.text = "ล้างคำแปลที่เก็บไว้แล้ว" } } }
    private fun version() = packageManager.getPackageInfo(packageName, 0).versionName ?: "0.0.0"

    @Suppress("DEPRECATION")
    private fun bars() {
        val hide = full || video != null
        top.visibility = if (hide) View.GONE else View.VISIBLE; bottom.visibility = top.visibility
        window.decorView.systemUiVisibility = if (hide) View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY else 0
    }

    // ---- โมเดล ----
    private fun ready() {
        val ok = model.ready(this)
        modeRow.visibility = if (ok) View.VISIBLE else View.GONE; (load.parent as View).visibility = if (ok) View.GONE else View.VISIBLE
        load.text = "โหลดโมเดล AI %.1f GB".format(model.size / 1e9)
        status.text = if (ok) "" else "ต้องโหลดโมเดลก่อนแปลครั้งแรก ควรต่อ Wi-Fi"
    }
    internal fun use(m: Model) {
        if (m == model) return
        if (downloading) { status.text = "หยุดโหลดก่อนแล้วค่อยเปลี่ยนโมเดล"; return }
        model = m; prefs.edit().putString("model", m.name).apply(); epoch++
        worker.execute { translator?.close(); translator = null }
        ready(); if (!m.ready(this)) setMode("off") else { status.text = "ใช้แบบ ${m.label} แล้ว"; redo() }
    }
    private fun download() {
        if (downloading) { downloading = false; return }
        downloading = true; awake()
        val m = model; load.text = "หยุดโหลด"; status.text = "กำลังเชื่อมต่อ…"
        Thread {
            val error = runCatching {
                m.download(this, { !downloading || isDestroyed }) { n ->
                    ui.post { status.text = if (n >= m.size) "กำลังตรวจไฟล์…" else "โหลดแล้ว %.2f / %.2f GB เปิดแอพค้างไว้".format(n / 1e9, m.size / 1e9) }
                }
            }.exceptionOrNull()
            ui.post {
                downloading = false; awake(); ready()
                if (error != null) { Log.w("manga", "download", error); status.text = "โหลดไม่สำเร็จ: ${error.message ?: "เน็ตหลุด"} กดอีกครั้งเพื่อโหลดต่อ" }
            }
        }.start()
    }
    private fun awake() { if (jobs > 0 || downloading || updating) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }

    // ---- แปล ----
    internal fun choose(m: String) {
        if (!isWeb(web.url)) { status.text = "เปิดเว็บที่จะอ่านก่อน"; return }
        // แจ้งเตือนที่ค้างไว้ต้องขออนุญาตก่อน ถามครั้งเดียว ไม่อนุญาตก็ยังแปลได้
        if (Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("asked_notify", false) && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            prefs.edit().putBoolean("asked_notify", true).apply(); requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        setMode(if (mode == m) "off" else m); hostModes[host] = mode
        status.text = if (mode == "off") "หยุดแปลแล้ว" else "กำลังหาสิ่งที่ต้องแปล…"
    }
    private fun setMode(m: String) { mode = m; for ((k, b) in modes) { b.background = box(if (k == m) RED else GRAY); b.isSelected = k == m }; js("setMode('$m')") }
    internal fun show(v: Boolean) { showing = v; original.background = box(if (v) GRAY else RED); js("setVisible($v)") }
    private fun redo() { epoch++; js("redo()") }
    private fun js(call: String) = web.evaluateJavascript("window.__mt && __mt.$call", null)

    private fun poll() {
        val now = System.currentTimeMillis()
        if (!isWeb(web.url) || now - asked < 5000) return
        asked = now; val w = web
        w.evaluateJavascript("window.__mt ? (__mt.poll ? __mt.poll() : 0) : document.readyState == 'loading' || !document.body ? 0 : 1") { r ->
            if (w !== web) return@evaluateJavascript
            asked = 0
            if (r == "1") inject() else if (r.startsWith("{")) JSONObject(r).let { o ->
                token = o.getString("token"); ahead = o.optBoolean("ahead")
                val wide = o.optInt("width"); if (wide > 0 && w.width > 0) { base = w.width.toFloat() / wide; @Suppress("DEPRECATION") showZoom(w.scale) }
                val q = o.getJSONArray("q")
                for (i in 0 until q.length()) runCatching { handle(token, q.getJSONArray(i)) }.onFailure { Log.w("manga", "message", it) }
            }
        }
    }
    private val script by lazy { val read = { n: String -> assets.open(n).bufferedReader().use { it.readText() } }; read("android.js").replace("/*INJECT*/", read("inject.js")) }
    private fun inject() {
        // ทีละงาน และแปลล่วงหน้าแค่จอเดียว เพื่อไม่ให้เครื่องร้อนกับภาพที่อาจไม่ได้อ่าน
        val state = JSONObject().put("mode", mode).put("visible", showing).put("thai", true).put("limit", JSONObject().put("images", 1).put("texts", 1).put("ahead", 1))
        web.evaluateJavascript(script.replace("/*STATE*/", JSONObject.quote(state.toString())), null)
    }
    private fun strings(a: JSONArray) = List(a.length()) { a.getString(it) }

    private fun handle(t: String, m: JSONArray) {
        when (m.getString(0)) {
            "hideSelectors" -> {
                val id = m.getInt(1); val url = m.getString(2); val classes = strings(m.getJSONArray(3)); val ids = strings(m.getJSONArray(4))
                io.execute { val s = JSONArray(ads.hide(url, classes, ids)).toString(); ui.post { js("reply('$t',$id,${JSONObject.quote(s)})") } }
            }
            "translateImage" -> {
                val id = m.getInt(1); val data = m.getString(2); val url = m.getString(3); val site = web.url ?: return; val agent = web.settings.userAgentString; val (name, notes) = series()
                run(t, "images", "done", id) { tr, live ->
                    val began = System.currentTimeMillis()
                    val raw = if (data.isNotEmpty()) Base64.decode(data, Base64.DEFAULT) else fetch(url, site, agent)
                    val (n, all) = tr.page(raw, name, notes, { s -> ui.post { if (live()) status.text = if (ahead) s.replace(Regex("กำลัง(แปล|อ่านตัวอักษร)"), "กำลังเตรียมหน้าถัดไป") else s } }) { p -> emit(live, "emit('$t','patch',$id,${JSONObject.quote(p.toString())})") }
                    val sec = Math.round((System.currentTimeMillis() - began) / 1000.0)
                    ui.post { if (live()) status.text = if (ahead) "เตรียมหน้าถัดไปแล้ว" else if (all == 0) "ไม่พบข้อความในภาพนี้" else if (n < all) "แปลได้ $n จาก $all บอลลูน ($sec วินาที)" else "แปลแล้ว $n บอลลูน ($sec วินาที)" }
                }
            }
            "translateTexts" -> {
                val id = m.getInt(1); val texts = strings(JSONArray(m.getString(2)))
                run(t, "page", "textDone", id) { tr, live ->
                    tr.texts(texts, { say(live, it) }) { i, s -> emit(live, "emit('$t','text',$id,$i,${JSONObject.quote(s)})") }
                    say(live, "แปลส่วนที่อยู่ใกล้จอแล้ว เลื่อนลงเพื่อแปลต่อ")
                }
            }
        }
    }
    private fun say(live: () -> Boolean, s: String) { ui.post { if (live()) status.text = s } }
    private fun emit(live: () -> Boolean, call: String) { ui.post { if (live()) js(call) } }

    /** ทำงานหนึ่งชิ้นบนเธรด AI แล้วบอกหน้าเว็บว่าเสร็จหรือไม่ */
    private fun run(t: String, kind: String, end: String, id: Int, work: (Translator, () -> Boolean) -> Unit) {
        val e = epoch; val m = model
        val live = { token == t && epoch == e && (mode == kind || mode == "both") && !isDestroyed }
        jobs++; awake(); KeepAlive.start(this)
        worker.execute {
            var ok = false
            if (live()) try {
                val tr = translator ?: Translator(applicationContext, m.file(this), saved).also { translator = it }
                tr.llm.halt = { !live() }
                work(tr, live); ok = true
            } catch (_: CancellationException) {
            } catch (x: Throwable) { Log.e("manga", "translate", x); say(live, "แปลไม่สำเร็จ: ${x.message}") }
            ui.post {
                jobs--; awake(); if (live()) js("emit('$t','$end',$id,$ok)")
            }
        }
    }

    /** ภาพข้ามโดเมนที่หน้าเว็บอ่านให้ไม่ได้: โหลดเองด้วยข้อมูลเดียวกับที่เบราว์เซอร์ใช้ */
    private fun fetch(url: String, site: String, agent: String): ByteArray {
        if (!url.startsWith("http")) throw IOException("เว็บนี้ไม่ยอมให้อ่านภาพ")
        val http = URL(url).openConnection() as HttpURLConnection
        http.connectTimeout = 15_000; http.readTimeout = 30_000
        http.setRequestProperty("User-Agent", agent); http.setRequestProperty("Referer", URL(site).let { "${it.protocol}://${it.authority}/" })
        CookieManager.getInstance().getCookie(url)?.let { http.setRequestProperty("Cookie", it) }
        try {
            if (http.responseCode != 200) throw IOException("โหลดภาพไม่ได้ (${http.responseCode})")
            return http.inputStream.use { input ->
                val out = ByteArrayOutputStream(); val buf = ByteArray(1 shl 16)
                while (true) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > MAX_IMAGE) throw IOException("ภาพใหญ่เกินไป") }
                out.toByteArray()
            }
        } finally { http.disconnect() }
    }

    // ---- อัปเดต ----
    private fun maintain() {
        if (System.currentTimeMillis() - maintained < MAINTAIN_MS) return
        maintained = System.currentTimeMillis()
        io.execute {
            runCatching { ads.refresh() }.onFailure { Log.w("manga", "ads", it) }
            runCatching { Update.check(version(), api) }.onFailure { Log.w("manga", "update", it) }.getOrNull()?.let { u ->
                ui.post { newer = u; offer("มีเวอร์ชัน ${u.version} แตะเพื่ออัปเดต") { update(u) } }
            }
        }
    }
    private fun update(u: Update) {
        if (updating) return
        updating = true; awake(); status.text = "กำลังโหลดเวอร์ชัน ${u.version}…"
        Thread {
            val error = runCatching { u.install(this, u.download(this) { p -> ui.post { status.text = "โหลดเวอร์ชัน ${u.version} $p%" } }) }.exceptionOrNull()
            ui.post { updating = false; awake(); status.text = if (error != null) "อัปเดตไม่สำเร็จ: ${error.message}" else "กดยืนยันในหน้าต่างของระบบเพื่อติดตั้ง" }
        }.start()
    }

    // ---- วงจรของแอพ ----
    // โมเดลอยู่ในหน่วยความจำจนกว่าจะปัดแอพทิ้ง กลับมาจากแอพอื่นจึงแปลต่อได้ทันที
    override fun onStart() { super.onStart(); web.onResume(); asked = 0; ui.removeCallbacks(poller); ui.post(poller); maintain() }
    override fun onStop() { super.onStop(); ui.removeCallbacks(poller); web.onPause(); CookieManager.getInstance().flush() }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); web.saveState(out) }

    override fun onDestroy() {
        downloading = false; ui.removeCallbacksAndMessages(null); epoch++; KeepAlive.onFree = null; KeepAlive.stop(this); worker.execute { translator?.close() }; worker.shutdown(); io.shutdown(); web.destroy()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            video != null -> video?.second?.onCustomViewHidden()
            full -> { full = false; bars() }
            web.canGoBack() -> web.goBack()
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    companion object {
        private const val DARK = 0xFF1E1E1E.toInt(); private const val FIELD = 0xFF333333.toInt(); private const val RED = 0xFFC93A22.toInt(); private const val GRAY = 0xFF3A3A3A.toInt()
        internal var api = "https://api.github.com"
        internal var space = ""  // เทสต์ใช้การตั้งค่าและคำแปลแยกจากของผู้ใช้
    }
}
