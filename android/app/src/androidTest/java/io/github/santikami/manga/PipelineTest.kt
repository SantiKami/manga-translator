package io.github.santikami.manga

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.util.Base64
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.opencv.android.OpenCVLoader
import org.opencv.imgcodecs.Imgcodecs
import com.google.ai.edge.litertlm.SpeculativeDecodingMode
import java.io.File

/** รันบนเครื่องจริงกับภาพใน /data/local/tmp/manga/ (ดู tests/device.py) */
@RunWith(AndroidJUnit4::class)
class PipelineTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(app.filesDir, "test").apply { mkdirs() }
    private val images = File("/data/local/tmp/manga").listFiles { f -> f.name.startsWith("in_") }!!.sorted()

    private val model = Model.valueOf(InstrumentationRegistry.getArguments().getString("model") ?: "E2B")

    @Test fun ocr() {
        assertTrue(OpenCVLoader.initLocal()); assertTrue(images.isNotEmpty())
        val out = JSONObject()
        Ocr(app).use { ocr ->
            for (f in images) {
                val img = Imgcodecs.imread(f.path); val t = System.currentTimeMillis()
                val lines = ocr.read(img); val ms = System.currentTimeMillis() - t
                val list = JSONArray(); lines.forEach { list.put(JSONArray(listOf(it.x0, it.y0, it.x1, it.y1, it.text))) }
                val bubbles = JSONArray(); group(lines, img.cols(), img.rows()).forEach { bubbles.put(it.text) }
                out.put(f.name, JSONObject().put("ms", ms).put("lines", list).put("bubbles", bubbles))
            }
        }
        File(dir, "ocr.json").writeText(out.toString())
    }

    /** เทียบความเร็วเมื่อเปิด/ปิดการเดาคำล่วงหน้า (MTP) */
    @Test fun speed() {
        val texts = listOf("HOW'S THE TUTORING COMING ALONG, PROFESSOR?", "NOT BAD.", "BUT THERE'S PROBABLY TOO MUCH TO COVER TONIGHT.",
            "STILL HANGING IN THERE? GOOD FOR ONE MORE ROUND?", "THIS IS TAKING FOREVER.", "WHAT'S WITH YOU LATELY? SO HARSH...")
        val out = JSONObject()
        for (mode in SpeculativeDecodingMode.entries) Llm(app, model.file(app), mode).use { llm ->
            llm.load()
            repeat(2) { n ->
                val t = System.currentTimeMillis(); var first = 0L; var chars = 0
                llm.comic(texts, "speed$n", "") { _, s -> if (first == 0L) first = System.currentTimeMillis() - t; chars += s.length }
                val all = System.currentTimeMillis() - t
                out.put("$mode $n ${llm.backend}", "first line $first ms, all $all ms, ${chars * 1000 / all} chars/s")
            }
        }
        File(dir, "speed.json").writeText(out.toString(1))
    }

    @Test fun translate() {
        // เปิดแอพไว้หน้าจอด้วย ไม่อย่างนั้นระบบลดความเร็วจนตัวเลขไม่ตรงกับตอนใช้จริง
        val inst = InstrumentationRegistry.getInstrumentation()
        val a = inst.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        inst.runOnMainSync { a.setShowWhenLocked(true); a.window.decorView.keepScreenOn = true; a.web.loadUrl("about:blank") }; inst.uiAutomation.executeShellCommand("input keyevent KEYCODE_WAKEUP").close()
        val out = JSONObject()
        val saved = Saved(app, "-test").apply { forget(Long.MAX_VALUE) }  // ไม่แตะคำแปลของผู้ใช้
        Translator(app, model.file(app), saved).use { tr ->
            val t0 = System.currentTimeMillis(); tr.llm.load(); out.put("load_ms", System.currentTimeMillis() - t0).put("backend", tr.llm.backend)
            for (f in images) {
                val page = BitmapFactory.decodeFile(f.path).copy(Bitmap.Config.ARGB_8888, true); val canvas = Canvas(page); val lines = JSONArray()
                val t = System.currentTimeMillis(); var first = 0L
                val (n, all) = tr.page(f.readBytes(), "test", "", {}) { p ->
                    if (first == 0L) first = System.currentTimeMillis() - t
                    val png = Base64.decode(p.getString("png"), Base64.DEFAULT)
                    canvas.drawBitmap(BitmapFactory.decodeByteArray(png, 0, png.size), p.getInt("x").toFloat(), p.getInt("y").toFloat(), null)
                    lines.put(JSONArray(listOf(p.getString("src"), p.getString("dst"))))
                }
                out.put(f.name, JSONObject().put("ms", System.currentTimeMillis() - t).put("first_ms", first).put("done", n).put("all", all).put("lines", lines))
                File(dir, f.name.replace("in_", "out_") + ".png").outputStream().use { page.compress(Bitmap.CompressFormat.PNG, 100, it) }
                Log.i("manga", "test ${f.name} $n/$all")
            }
        }
        File(dir, "translate.json").writeText(out.toString())
    }
}
