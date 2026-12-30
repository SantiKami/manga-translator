package io.github.santikami.manga

import android.util.Log
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private const val MAX_AGE = 24 * 3600_000L

/** บล็อกโฆษณา รายการกรองชุดเดียวกับบนคอม อัปเดตเองทุก 24 ชม. */
class AdBlock(private val dir: File) {
    @Volatile private var filter: AdFilter? = null
    @Volatile var enabled = true
    @Volatile var page = ""  // หน้าที่เปิดอยู่ ใช้ตัดสินว่าคำขอมาจากเว็บไหน
    val blocked = AtomicInteger()
    val loaded get() = filter != null
    private val ready = CountDownLatch(1)
    private val lists = listOf("easylist", "easyprivacy")

    /** เรียกจากเธรดเบื้องหลัง */
    @Synchronized fun refresh() {
        dir.mkdirs()
        if (filter == null) try { build() } finally { ready.countDown() }
        var changed = false
        for (n in lists) {
            val f = File(dir, "$n.txt")
            if (f.exists() && System.currentTimeMillis() - f.lastModified() < MAX_AGE) continue
            runCatching {
                val http = URL("https://easylist.to/easylist/$n.txt").openConnection() as HttpURLConnection
                http.connectTimeout = 20_000; http.readTimeout = 30_000
                val text = try { http.inputStream.use { it.readBytes() }.decodeToString() } finally { http.disconnect() }
                if (text.length < 1000 || "[adblock" !in text.take(200).lowercase()) throw IOException("ไฟล์ที่ได้ไม่ใช่รายการกรอง")
                val tmp = File(dir, "$n.tmp"); tmp.writeText(text); if (!tmp.renameTo(f)) throw IOException("บันทึกไม่ได้")
                changed = true
            }.onFailure { Log.w("manga", "ad list $n", it) }
        }
        if (changed) build()
    }

    private fun build() {
        val texts = lists.map { File(dir, "$it.txt") }.filter { it.exists() }.map { it.readText() }
        val t = System.currentTimeMillis()
        if (texts.isNotEmpty()) filter = AdFilter(texts).also { Log.i("manga", "ad filter ${it.size} rules ${System.currentTimeMillis() - t} ms") }
    }

    fun matches(url: String, kinds: Int) = enabled && url.startsWith("http") && page.startsWith("http") && filter?.blocks(url, page, kinds) == true

    fun hide(url: String, classes: List<String>, ids: List<String>) = if (enabled) filter?.hide(url, classes, ids).orEmpty() else emptyList()

    /** คำตอบว่างแทนโฆษณา หรือ null เพื่อให้โหลดตามปกติ */
    fun intercept(r: WebResourceRequest): WebResourceResponse? {
        val url = r.url.toString()
        if (r.isForMainFrame) { page = url; return null }
        if (enabled) ready.await(8, TimeUnit.SECONDS)  // เพิ่งเปิดแอพ รายการกรองยังอ่านไม่เสร็จ (เธรดนี้ไม่ใช่เธรดหน้าจอ)
        if (!matches(url, kinds(url, r.requestHeaders["Accept"] ?: ""))) return null
        blocked.incrementAndGet()
        return WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
    }

    /** WebView ไม่บอกชนิดของคำขอ เดาจากหัว Accept และนามสกุลไฟล์ */
    private fun kinds(url: String, accept: String): Int = when {
        accept.startsWith("text/html") -> AdFilter.FRAME
        accept.startsWith("image/") -> AdFilter.IMAGE
        accept.startsWith("text/css") -> AdFilter.STYLE
        else -> when (url.substringBefore('?').substringBefore('#').substringAfterLast('/').substringAfterLast('.', "").lowercase()) {
            "js", "mjs" -> AdFilter.SCRIPT
            "css" -> AdFilter.STYLE
            "png", "jpg", "jpeg", "gif", "webp", "avif", "svg" -> AdFilter.IMAGE
            "woff", "woff2", "ttf", "otf" -> AdFilter.FONT
            "mp4", "webm", "mp3", "m3u8", "ts" -> AdFilter.MEDIA or AdFilter.XHR
            else -> AdFilter.SCRIPT or AdFilter.XHR or AdFilter.PING or AdFilter.MEDIA or AdFilter.OTHER
        }
    }
}
