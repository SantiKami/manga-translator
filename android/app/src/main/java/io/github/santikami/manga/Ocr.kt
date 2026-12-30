package io.github.santikami.manga

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.RotatedRect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

private const val TILE = 1800
private const val OVERLAP = 240

/** PP-OCRv6 small โมเดลและขั้นตอนเดียวกับ RapidOCR ที่ใช้บนคอม */
class Ocr(context: Context) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val options = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(4)
        setCPUArenaAllocator(false); setMemoryPatternOptimization(false)  // คืนหน่วยความจำทันที เหลือไว้ให้โมเดลแปล
    }
    private val det = env.createSession(context.assets.open("det.onnx").use { it.readBytes() }, options)
    private val rec = env.createSession(context.assets.open("rec.onnx").use { it.readBytes() }, options)
    private val chars = listOf("") + rec.metadata.customMetadata.getValue("character").split("\n").map { it.trimEnd('\r') }.dropLastWhile { it.isEmpty() } + " "

    override fun close() { det.close(); rec.close(); options.close() }

    /** img เป็น BGR */
    fun read(img: Mat): List<Line> {
        val w = img.cols(); val h = img.rows()
        // แถบเว็บตูนยาว: ตัดเป็นช่วงเพื่อไม่ให้ตัวหนังสือถูกย่อ
        val tops = if (h > max(TILE + OVERLAP, 2 * w)) (0 until max(1, h - OVERLAP) step TILE - OVERLAP).toList() else listOf(0)
        return tops.flatMapIndexed { i, top ->
            val bottom = if (tops.size == 1) h else min(h, top + TILE)
            val lo = if (i > 0) top + OVERLAP / 2.0 else -1.0
            val hi = if (bottom < h) bottom - OVERLAP / 2.0 else h + 1.0
            page(img.submat(top, bottom, 0, w)).map { (box, text) ->
                val q = Array(4) { Point(box[it].x, box[it].y + top) }
                Line(q.minOf { it.x }, q.minOf { it.y }, q.maxOf { it.x }, q.maxOf { it.y }, text, q)
            }.filter { (it.y0 + it.y1) / 2 >= lo && (it.y0 + it.y1) / 2 < hi }
        }
    }

    private fun page(src: Mat): List<Pair<Array<Point>, String>> {
        val longest = max(src.cols(), src.rows())
        val img = if (longest > 2000) resized(src, 2000.0 / longest) else src
        val boxes = detect(img)
        val texts = recognize(boxes.map { crop(img, it) })
        val kx = src.cols().toDouble() / img.cols(); val ky = src.rows().toDouble() / img.rows()
        return boxes.zip(texts).filter { it.second.second >= 0.6 && it.second.first.isNotBlank() }
            .map { (b, t) -> Array(4) { Point(b[it].x * kx, b[it].y * ky) } to t.first.trim() }
    }

    private fun resized(m: Mat, k: Double): Mat {
        fun side(v: Int) = max(32, round((v * k).toInt() / 32.0).toInt() * 32)
        return Mat().also { Imgproc.resize(m, it, Size(side(m.cols()).toDouble(), side(m.rows()).toDouble())) }
    }

    private fun run(s: OrtSession, data: FloatBuffer, vararg shape: Long): Pair<LongArray, FloatBuffer> =
        OnnxTensor.createTensor(env, data, shape).use { x ->
            s.run(mapOf("x" to x)).use { r -> (r[0] as OnnxTensor).let { it.info.shape to it.floatBuffer } }
        }

    /** เขียนภาพ BGR เป็น CHW ช่วง -1..1 ลงใน out ที่ตำแหน่ง at โดยแต่ละแถวกว้าง stride */
    private fun put(m: Mat, out: FloatBuffer, at: Int, stride: Int) {
        val w = m.cols(); val h = m.rows(); val px = ByteArray(w * h * 3)
        (if (m.isContinuous) m else m.clone()).get(0, 0, px)
        for (c in 0 until 3) for (y in 0 until h) {
            var p = at + (c * h + y) * stride; var i = y * w * 3 + c
            repeat(w) { out.put(p++, (px[i].toInt() and 255) / 127.5f - 1f); i += 3 }
        }
    }

    private fun floats(n: Int) = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

    private fun corners(r: RotatedRect): Array<Point> {
        val p = arrayOfNulls<Point>(4).also { r.points(it) }.map { it!! }.sortedBy { it.x }
        val (tl, bl) = p.take(2).sortedBy { it.y }; val (tr, br) = p.drop(2).sortedBy { it.y }
        return arrayOf(tl, tr, br, bl)
    }

    private fun detect(img: Mat): List<Array<Point>> {
        val small = resized(img, max(1.0, 736.0 / min(img.cols(), img.rows())))
        val w = small.cols(); val h = small.rows()
        val (_, out) = run(det, floats(w * h * 3).also { put(small, it, 0, w) }, 1, 3, h.toLong(), w.toLong())
        val pred = Mat(h, w, CvType.CV_32F).also { it.put(0, 0, FloatArray(w * h).also(out::get)) }
        val bits = Mat()
        Core.compare(pred, Scalar(0.3), bits, Core.CMP_GT)
        Imgproc.dilate(bits, bits, Mat.ones(2, 2, CvType.CV_8U))
        val contours = mutableListOf<MatOfPoint>()
        Imgproc.findContours(bits, contours, Mat(), Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE)
        val kx = img.cols().toDouble() / w; val ky = img.rows().toDouble() / h
        return contours.take(1000).mapNotNull { c ->
            val r = Imgproc.minAreaRect(MatOfPoint2f(*c.toArray()))
            if (min(r.size.width, r.size.height) < 3 || score(pred, corners(r)) < 0.5) return@mapNotNull null
            // ขยายกรอบออกทุกด้านเท่ากับ unclip ของ DBNet (กรอบเป็นสี่เหลี่ยมอยู่แล้ว)
            val grow = r.size.area() * 1.6 / (2 * (r.size.width + r.size.height))
            r.size = Size(r.size.width + 2 * grow, r.size.height + 2 * grow)
            corners(r).also { q -> for (p in q) { p.x = round(p.x * kx).coerceIn(0.0, img.cols() - 1.0); p.y = round(p.y * ky).coerceIn(0.0, img.rows() - 1.0) } }
                .takeIf { (a, b, _, d) -> hypot(a.x - b.x, a.y - b.y) > 4 && hypot(a.x - d.x, a.y - d.y) > 4 }
        }
    }

    private fun score(pred: Mat, box: Array<Point>): Double {
        val x0 = floor(box.minOf { it.x }).toInt().coerceIn(0, pred.cols() - 1); val x1 = ceil(box.maxOf { it.x }).toInt().coerceIn(0, pred.cols() - 1)
        val y0 = floor(box.minOf { it.y }).toInt().coerceIn(0, pred.rows() - 1); val y1 = ceil(box.maxOf { it.y }).toInt().coerceIn(0, pred.rows() - 1)
        val mask = Mat.zeros(y1 - y0 + 1, x1 - x0 + 1, CvType.CV_8U)
        Imgproc.fillPoly(mask, listOf(MatOfPoint(*Array(4) { Point(floor(box[it].x - x0), floor(box[it].y - y0)) })), Scalar(1.0))
        return Core.mean(pred.submat(y0, y1 + 1, x0, x1 + 1), mask).`val`[0]
    }

    private fun crop(img: Mat, p: Array<Point>): Mat {
        fun d(a: Point, b: Point) = hypot(a.x - b.x, a.y - b.y)
        val w = max(1, max(d(p[0], p[1]), d(p[2], p[3])).toInt()).toDouble(); val h = max(1, max(d(p[0], p[3]), d(p[1], p[2])).toInt()).toDouble()
        val m = Imgproc.getPerspectiveTransform(MatOfPoint2f(*p), MatOfPoint2f(Point(0.0, 0.0), Point(w, 0.0), Point(w, h), Point(0.0, h)))
        val out = Mat()
        Imgproc.warpPerspective(img, out, m, Size(w, h), Imgproc.INTER_CUBIC, Core.BORDER_REPLICATE, Scalar(0.0))
        if (h / w >= 1.5) Core.rotate(out, out, Core.ROTATE_90_COUNTERCLOCKWISE)
        return out
    }

    private fun recognize(crops: List<Mat>): List<Pair<String, Double>> {
        val result = arrayOfNulls<Pair<String, Double>>(crops.size)
        fun ratio(i: Int) = crops[i].cols().toDouble() / crops[i].rows()
        for (batch in crops.indices.sortedBy(::ratio).chunked(6)) {
            val w = (48 * max(320.0 / 48, batch.maxOf(::ratio))).toInt()
            val input = floats(batch.size * 3 * 48 * w)
            batch.forEachIndexed { k, i ->
                val line = Mat()
                Imgproc.resize(crops[i], line, Size(min(w, ceil(48 * ratio(i)).toInt()).toDouble(), 48.0))
                put(line, input, k * 3 * 48 * w, w)
            }
            val (shape, out) = run(rec, input, batch.size.toLong(), 3, 48, w.toLong())
            val steps = shape[1].toInt(); val classes = shape[2].toInt(); val row = FloatArray(classes)
            for (i in batch) {
                val text = StringBuilder(); var sum = 0.0; var n = 0; var last = -1
                repeat(steps) {
                    out.get(row)
                    var best = 0
                    for (c in 1 until classes) if (row[c] > row[best]) best = c
                    if (best != 0 && best != last) { text.append(chars[best]); sum += row[best]; n++ }
                    last = best
                }
                result[i] = text.toString() to if (n > 0) sum / n else 0.0
            }
        }
        return result.map { it!! }
    }
}
