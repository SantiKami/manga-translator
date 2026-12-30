package io.github.santikami.manga

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** เปิดแอพจริงกับเว็บจำลองบนคอม (tests/device.py --app เปิดเว็บและต่อพอร์ตให้) */
@RunWith(AndroidJUnit4::class)
class AppTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app: Context = inst.targetContext
    private lateinit var a: MainActivity
    private var loads = 0

    private fun <T> ui(f: () -> T): T { var r: T? = null; inst.runOnMainSync { r = f() }; @Suppress("UNCHECKED_CAST") return r as T }
    private fun js(code: String): String {
        val done = CountDownLatch(1); var r = ""
        ui { a.web.evaluateJavascript(code) { r = it; done.countDown() } }; done.await(2, TimeUnit.SECONDS); return r  // คำตอบหายได้ถ้าหน้าเปลี่ยนพอดี
    }
    private fun until(what: String, seconds: Int, f: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1000
        while (!f()) { if (System.currentTimeMillis() > end) { shot("app_failed.png"); throw AssertionError("$what; status=${ui { a.status.text }}, jobs=${ui { a.jobs }}, mode=${a.mode}") }; Thread.sleep(100) }
    }
    private fun shot(name: String) = File(File(app.filesDir, "test").apply { mkdirs() }, name).outputStream().use { inst.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it) }
    private fun load(path: String) {
        val n = ++loads; ui { a.web.loadUrl("http://manga.localhost:8795$path?$n") }
        until("load $path", 15) { js("location.pathname + location.search + document.readyState + [...document.images].every(i => i.complete) + typeof __mt") == "\"$path?${n}completetrueobject\"" }
    }
    private fun mode(m: String) = ui { a.modes.getValue(m).performClick() }
    private val drawn get() = js("window.drawn || 0").toInt()  // แผ่นแปะที่วาดแล้ว
    private val overlays get() = js("[...document.images].filter(i => i.nextElementSibling && i.nextElementSibling.style.pointerEvents == 'none' && i.nextElementSibling.style.display != 'none').length").toInt()
    private val thai get() = js("[p1, p2].every(e => /[ก-๙]/.test(e.textContent))") == "true"
    private fun check(what: String, ok: Boolean) { if (!ok) shot("app_failed.png"); assertTrue("$what; status=${ui { a.status.text }}", ok) }

    private fun start() {
        MainActivity.space = "-test"
        app.getSharedPreferences("app-test", Context.MODE_PRIVATE).edit().clear().commit(); Saved(app, "-test").forget(Long.MAX_VALUE)
        a = inst.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        ui { a.setShowWhenLocked(true); a.window.decorView.keepScreenOn = true }; inst.uiAutomation.executeShellCommand("input keyevent KEYCODE_WAKEUP").close(); Thread.sleep(1500)
        ui { a.use(Model.valueOf(InstrumentationRegistry.getArguments().getString("model") ?: "E2B")) }
        until("home", 10) { js("document.title") == "\"หน้าแรก\"" }; until("ad lists", 60) { a.ads.loaded }; Thread.sleep(800)
    }

    @Test fun translates() {
        start(); shot("app_home.png")
        load("/both"); val before = js("doc.innerHTML"); Thread.sleep(2500)
        check("nothing before choosing", drawn == 0 && js("doc.innerHTML") == before && a.mode == "off")
        check("ad script blocked", js("adRan") == "-1" && a.ads.blocked.get() > 0); check("ad box hidden", js("getComputedStyle(ad_top).display") == "\"none\"")
        mode("images"); until("6 bubbles", 100) { drawn == 6 && ui { a.jobs } == 0 }; check("only the image", js("doc.innerHTML") == before && overlays == 1)
        js("scrollTo(0, 9999)"); Thread.sleep(600); shot("app_images.png")
        ui { a.original.performClick() }; Thread.sleep(500); check("original shown", overlays == 0); ui { a.original.performClick() }; Thread.sleep(500); check("translation back", overlays == 1)
        js("scrollTo(0, 0)"); mode("both"); until("text too", 60) { thai && ui { a.jobs } == 0 }; check("image stays", overlays == 1 && drawn == 6)
        check("link and code kept " + js("p1.innerHTML"), js("/[ก-๙]/.test(p1.querySelector('a').textContent) && p1.querySelector('a').getAttribute('href') == '/x' && p1.querySelector('code').textContent == 'npm install'") == "true")
        Thread.sleep(300); shot("app_both.png")
        mode("page"); Thread.sleep(500); check("page only", overlays == 0 && thai); mode("page"); Thread.sleep(500); check("restored", js("doc.innerHTML") == before && a.mode == "off")

        load("/both"); val t = System.currentTimeMillis(); mode("both"); until("from cache", 6) { drawn == 6 && thai }; println("cache ${System.currentTimeMillis() - t} ms")
        // เปลี่ยนหน้าระหว่างแปล: หน้าเดิมต้องหยุด และผลเก่าไม่โผล่หน้าใหม่
        ui { a.saveSeries("t", "ทุกคนพูดสุภาพ") }; until("again", 10) { ui { a.jobs } > 0 }; check("series", ui { a.series() } == "t" to "ทุกคนพูดสุภาพ"); Thread.sleep(1500)
        load("/text"); until("idle", 40) { ui { a.jobs } == 0 }; check("nothing pasted", drawn == 0)
        // ภาพจากโดเมนอื่นที่เช็ก Referer แปลเองทีละภาพ
        load("/cross"); until("cross image", 60) { drawn >= 6 }; js("scrollTo(0, 9999)"); until("second image", 60) { drawn >= 11 && overlays == 2 && ui { a.jobs } == 0 }; mode("both"); ui { a.finish() }
    }

    /** เว็บจริงจาก device.py --site URL: แปลภาพแรกที่ใหญ่พอ */
    @Test fun site() {
        val url = InstrumentationRegistry.getArguments().getString("url"); assumeTrue(url != null); start()
        ui { a.open(url!!) }; until("loaded", 40) { js("document.readyState + typeof __mt") == "\"completeobject\"" }; Thread.sleep(2000); shot("app_site0.png")
        js("[...document.images].filter(i => i.offsetHeight > 300 && i.offsetWidth > 250)[3]?.scrollIntoView()"); Thread.sleep(2500); mode("images")
        Thread.sleep(3000); until("translated", 110) { ui { a.status.text }.let { it.startsWith("แปลแล้ว") || it.startsWith("แปลได้") } }; Thread.sleep(500); shot("app_site.png")
        println(js("JSON.stringify([...document.images].map(i => [i.naturalWidth, i.offsetWidth, i.offsetHeight]).slice(0, 12))")); println(a.ads.blocked.get()); ui { a.finish() }
    }

    /** ซูมหรือเว็บสร้างภาพเดิมใหม่ระหว่างแปล ต้องแปลต่อจากเดิม ไม่เริ่มใหม่ */
    @Test fun zooming() {
        start(); load("/reader"); until("reader ready", 8) { js("document.images.length") == "1" }; val pixels = { js("(() => { const h = document.images[0].nextElementSibling; return h && h.style.pointerEvents == 'none' ? 1 : 0 })()") == "1" }
        mode("images"); until("started", 60) { drawn >= 2 }; val made = js("made").toInt()
        for (i in 1..4) { ui { a.zoom(if (i % 2 == 1) 1 else -1) }; Thread.sleep(900); check("overlay kept after zoom $i, jobs ${ui { a.jobs }}", pixels() && ui { a.jobs } <= 1) }
        println("images made by zooming: ${js("made").toInt() - made}, innerWidth ${js("innerWidth")}")
        js("make()"); Thread.sleep(900); check("overlay moved to the new image", js("made").toInt() > made && pixels())
        until("done", 60) { ui { a.jobs } == 0 }; Thread.sleep(700); check("each bubble drawn once: $drawn", drawn == 6); js("make()"); Thread.sleep(1500); check("still once: $drawn", drawn == 6 && pixels()); mode("images")
        // ซูมอยู่: แปลเฉพาะที่เห็นกับที่ใกล้ๆ กลับเป็น 100% จึงเตรียมภาพถัดไป และต้องบอกว่าเป็นหน้าถัดไป
        load("/two"); for (i in 1..3) { ui { a.zoom(1) }; Thread.sleep(500) }; check("zoomed", js("visualViewport.scale").toFloat() > 1.8f)
        mode("images"); until("page in view", 60) { drawn == 6 && ui { a.jobs } == 0 }; Thread.sleep(1500); check("no other page while zoomed in, jobs ${ui { a.jobs }}", drawn == 6 && overlays == 1 && ui { a.jobs } == 0)
        ui { a.zoom(0) }; val said = LinkedHashSet<String>(); until("next page", 60) { said += ui { a.status.text.toString() }; drawn >= 11 && overlays == 2 && ui { a.jobs } == 0 }; check("always says it is the next page: $said", said.count { "หน้าถัดไป" in it } > 2 && said.none { it.startsWith("กำลังแปล") || it.startsWith("กำลังอ่าน") }); check("first page untouched", drawn <= 13); ui { a.finish() }
    }

    /** device.py --update: แอพเจอรุ่นใหม่เอง โหลด แล้วระบบต้องขึ้นหน้าต่างให้ผู้ใช้ยืนยัน (ปลดล็อกจอไว้) */
    @Test fun updates() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("update") != null); MainActivity.api = "http://127.0.0.1:8795"; start()
        until("offer", 40) { ui { a.offer.visibility } == View.VISIBLE }; check("names the version", "9.9.9" in ui { a.offer.text }); shot("app_offer.png"); ui { a.offer.performClick() }
        until("downloaded", 60) { ui { a.status.text }.contains("ยืนยัน") || ui { a.status.text }.contains("ไม่สำเร็จ") }; check("ready to install", ui { a.status.text }.contains("ยืนยัน"))
        until("system asks", 20) { ui { !a.hasWindowFocus() } }; Thread.sleep(1500); shot("app_install.png")
        inst.uiAutomation.executeShellCommand("input keyevent KEYCODE_BACK").close(); Thread.sleep(800); ui { a.finish() }
    }

    /** ไม่ต้องใช้โมเดล */
    @Test fun browses() {
        start()
        val scale = { js("visualViewport.scale").toFloat() }
        load("/both"); ui { a.zoom(1) }; until("zoom on a page that forbids it", 4) { scale() in 1.2f..1.3f && ui { a.percent.text } == "125%" }; Thread.sleep(2200); check("zoom stays", scale() in 1.2f..1.3f); shot("app_zoom.png")
        load("/both"); until("zoom kept for this site", 4) { scale() in 1.2f..1.3f }; Thread.sleep(1000); ui { a.zoom(0) }; until("100%", 4) { scale() < 1.02f && ui { a.percent.text } == "100%" }; Thread.sleep(1500); check("stays 100%", scale() < 1.02f)

        ui { a.toggleMark() }; load("/both"); check("star empty", ui { a.star.text } == "☆"); ui { a.toggleMark() }
        check("same title kept apart", ui { a.marks() }.let { it.has("t") && it.has("t (2)") } && ui { a.star.text } == "★"); ui { a.toggleMark() }; check("removed", !ui { a.marks() }.has("t (2)"))

        // ลิงก์ข้ามเว็บที่เปิดหน้าต่างใหม่: ต้องกดยืนยัน และเว็บใหม่เริ่มที่ยังไม่แปล
        mode("images"); val at = IntArray(2); ui { a.web.getLocationOnScreen(at) }
        val (x, y) = js("(r => r.x + r.width / 2 + ',' + (r.y + r.height / 2))(out.firstChild.getBoundingClientRect())").trim('"').split(',').map { it.toFloat() * app.resources.displayMetrics.density }
        val now = SystemClock.uptimeMillis()
        for ((k, act) in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP).withIndex()) inst.sendPointerSync(MotionEvent.obtain(now, now + 60 * k, act, at[0] + x, at[1] + y, 0))
        until("offer", 8) { ui { a.offer.visibility } == View.VISIBLE }; check("offer names the site", ui { a.offer.text } == "เปิดลิงก์ไป localhost"); ui { a.offer.performClick() }
        until("other site", 10) { js("location.host + typeof __mt") == "\"localhost:8795object\"" }; check("new site starts off", a.mode == "off")
        ui { a.moved("https://www.google.com/sorry/index?continue=https://www.google.com/search%3Fq%3Druri%2Bdragon&q=x") }; check("offers duckduckgo", ui { a.offer.text } == "ค้นคำนี้ใน DuckDuckGo" && ui { a.offer.visibility } == View.VISIBLE)
        ui { a.home() }; until("home shows saved", 8) { js("[...document.links].some(l => l.textContent == 't')") == "true" }
        ui { a.finish() }
    }
}
