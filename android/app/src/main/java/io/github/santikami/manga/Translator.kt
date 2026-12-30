package io.github.santikami.manga

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.core.MatOfByte
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.io.ByteArrayOutputStream
import java.io.File

private const val CACHE_FORMAT = 2

/** ภาพ -> OCR -> จัดกลุ่ม -> แปล -> แผ่นแปะ ทุกอย่างทำในเครื่อง เรียกจากเธรดงานเดียว */
class Translator(private val context: Context, private val model: File, private val saved: Saved) : AutoCloseable {
    val llm = Llm(context, model)
    private val ocr by lazy { check(OpenCVLoader.initLocal()) { "เปิด OpenCV ไม่ได้" }; Ocr(context) }

    override fun close() { llm.close() }

    /** onPatch(json ของแผ่นแปะ) ถูกเรียกทีละบอลลูน; คืน (แปลได้, ทั้งหมด) */
    fun page(data: ByteArray, series: String, notes: String, status: (String) -> Unit, onPatch: (JSONObject) -> Unit): Pair<Int, Int> {
        val file = File(saved.pages, saved.key(data, "$CACHE_FORMAT ${model.name} $notes") + ".json")
        runCatching { JSONArray(file.readText()) }.getOrNull()?.let { old ->
            val patches = List(old.length()) { old.getJSONObject(it) }
            patches.forEach(onPatch)
            llm.remember(series, patches.map { it.getString("src") to it.getString("dst") })
            return patches.size to patches.size
        }
        val t0 = System.currentTimeMillis()
        status("กำลังอ่านตัวอักษร…")
        ocr  // เปิด OpenCV ก่อนใช้ Mat
        val img = decode(data)
        val bubbles = group(ocr.read(img), img.cols(), img.rows())
        val t1 = System.currentTimeMillis()
        if (bubbles.isEmpty()) return 0 to 0
        if (llm.backend.isEmpty()) status("กำลังเปิดโมเดล ครั้งแรกอาจใช้เวลาเกือบนาที…")
        llm.load()
        val t2 = System.currentTimeMillis()
        val patches = mutableListOf<JSONObject>()
        status("กำลังแปล 0/${bubbles.size}")
        bubbles.chunked(20).forEachIndexed { c, chunk ->
            llm.comic(chunk.map { it.text }, series, notes) { k, text ->
                val b = chunk[k]; val p = render(img, b, text, bubbles - b)
                val png = ByteArrayOutputStream().also { p.bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
                patches += JSONObject().put("x", p.x).put("y", p.y).put("w", p.bitmap.width).put("h", p.bitmap.height).put("iw", img.cols())
                    .put("png", Base64.encodeToString(png, Base64.NO_WRAP)).put("src", b.text).put("dst", text)
                onPatch(patches.last()); status("กำลังแปล ${patches.size}/${bubbles.size}")
            }
        }
        Log.i("manga", "page ${img.cols()}x${img.rows()}: ocr ${t1 - t0} ms, load ${t2 - t1} ms, ${patches.size}/${bubbles.size} bubbles ${System.currentTimeMillis() - t2} ms on ${llm.backend}")
        if (patches.size == bubbles.size) runCatching { file.writeText(JSONArray(patches).toString()) }
        return patches.size to bubbles.size
    }

    /** แปลข้อความหน้าเว็บ onText(i, คำแปล) ถูกเรียกทันทีที่แต่ละย่อหน้าเสร็จ */
    fun texts(texts: List<String>, status: (String) -> Unit, onText: (Int, String) -> Unit) {
        val keys = texts.map { saved.key(it.toByteArray(), "$CACHE_FORMAT ${model.name}") }
        val todo = texts.indices.filter { i -> saved.text(keys[i])?.also { onText(i, it) } == null }
        if (todo.isEmpty()) return
        if (llm.backend.isEmpty()) status("กำลังเปิดโมเดล ครั้งแรกอาจใช้เวลาเกือบนาที…")
        llm.load(); status("กำลังแปลหน้าเว็บ…")
        val t = System.currentTimeMillis(); var n = 0
        llm.web(todo.map { texts[it] }) { j, s -> n++; saved.put(keys[todo[j]], s); onText(todo[j], s) }
        Log.i("manga", "web $n/${todo.size} paragraphs, ${todo.sumOf { texts[it].length }} chars, ${System.currentTimeMillis() - t} ms")
    }

    private fun decode(data: ByteArray): Mat {
        val m = Imgcodecs.imdecode(MatOfByte(*data), Imgcodecs.IMREAD_COLOR)
        if (!m.empty()) return m
        val bmp = BitmapFactory.decodeByteArray(data, 0, data.size) ?: error("อ่านไฟล์ภาพไม่ได้")  // เช่น AVIF
        return Mat().also { Utils.bitmapToMat(bmp, it); Imgproc.cvtColor(it, it, Imgproc.COLOR_RGBA2BGR) }
    }
}
