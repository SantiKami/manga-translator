package io.github.santikami.manga

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.icu.text.BreakIterator
import android.icu.util.ULocale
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
import org.opencv.photo.Photo
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

class Patch(val x: Int, val y: Int, val bitmap: Bitmap)

/** แบ่งเป็นชิ้นที่ขึ้นบรรทัดใหม่ได้ (ภาษาไทยไม่มีช่องว่างระหว่างคำ) */
private fun segments(text: String): List<String> {
    val it = BreakIterator.getLineInstance(ULocale("th")); it.setText(text)
    val cuts = generateSequence(it.first()) { _ -> it.next().takeIf { n -> n != BreakIterator.DONE } }.toList()
    return cuts.zipWithNext { a, b -> text.substring(a, b) }
}

private fun wrap(segs: List<String>, paint: Paint, w: Double): List<String> {
    val lines = mutableListOf<String>(); var cur = ""
    for (s in segs) {
        if (cur.isNotEmpty() && paint.measureText((cur + s).trimEnd()) > w) { lines += cur.trimEnd(); cur = s } else cur += s
    }
    return lines + cur.trimEnd()
}

private class Layout(val paint: Paint, val lines: List<String>, val step: Double) {
    val width get() = lines.maxOf { paint.measureText(it).toDouble() }
}

private fun layout(text: String, w: Double, h: Double, maxPx: Double): Layout {
    val segs = segments(text)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { typeface = Typeface.create(Typeface.SANS_SERIF, 600, false) }
    var lines = listOf(text); var step = 0.0
    for (px in maxPx.toInt() downTo 9) {
        paint.textSize = px.toFloat(); lines = wrap(segs, paint, w); step = px * 1.28
        if (step * lines.size <= h && lines.maxOf { paint.measureText(it) } <= w) break
    }
    // บีบความกว้างลงเท่าที่จำนวนบรรทัดไม่เพิ่ม เพื่อไม่ให้บรรทัดสุดท้ายเหลือคำเดียว
    for (k in 19 downTo 8) { val tighter = wrap(segs, paint, w * k / 20); if (tighter.size > lines.size) break; lines = tighter }
    return Layout(paint, lines, step)
}

private fun Mat.bytes() = ByteArray(rows() * cols() * channels()).also { (if (isContinuous) this else clone()).get(0, 0, it) }
private fun Double.i() = toInt()

/** ลบข้อความเดิมแล้ววาดคำแปล เฉพาะบริเวณบอลลูน (กติกาเดียวกับ render() ใน app/engine.py) */
fun render(img: Mat, bubble: Bubble, text: String, others: List<Bubble>): Patch {
    val H = img.rows(); val W = img.cols()
    val size = bubble.lines.map { it.size }.sorted().let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 }
    val my = 0.6 * (bubble.y1 - bubble.y0) + size
    val mx = 0.6 * (bubble.x1 - bubble.x0) + size + if (bubble.lines[0].vertical) 2 * size else 0.0
    val X0 = max(0.0, bubble.x0 - mx).i(); val Y0 = max(0.0, bubble.y0 - my).i()
    val X1 = min(W.toDouble(), bubble.x1 + mx).i(); val Y1 = min(H.toDouble(), bubble.y1 + my).i()
    var roi = img.submat(Y0, Y1, X0, X1).clone()
    val rw = roi.cols(); val rh = roi.rows(); val total = rw * rh
    val pad = min(10, max(2, (size * 0.12).i()))
    val maskM = Mat.zeros(rh, rw, CvType.CV_8U); val coreM = Mat.zeros(rh, rw, CvType.CV_8U)
    for (l in bubble.lines) {
        val r = Imgproc.minAreaRect(MatOfPoint2f(*l.quad))
        val k = min(r.size.width, r.size.height) * 0.25  // แกนกลางของบรรทัด: ตัวหนังสือผ่านแน่ เส้นขอบบอลลูนไม่ผ่าน
        for ((m, grow) in listOf(maskM to 2.0 * pad, coreM to -2 * k)) {
            val p = arrayOfNulls<Point>(4)
            RotatedRect(Point(r.center.x - X0, r.center.y - Y0), Size(max(1.0, r.size.width + grow), max(1.0, r.size.height + grow)), r.angle).points(p)
            Imgproc.fillConvexPoly(m, MatOfPoint(*Array(4) { Point(round(p[it]!!.x), round(p[it]!!.y)) }), Scalar(255.0))
        }
    }
    val k3 = Mat.ones(3, 3, CvType.CV_8U)
    val mask = maskM.bytes(); val core = coreM.bytes()
    var px = roi.bytes()
    fun ch(i: Int, c: Int) = px[i * 3 + c].toInt() and 255
    val wide = Mat().also { Imgproc.dilate(maskM, it, Mat.ones(5, 5, CvType.CV_8U)) }.bytes()
    val ring = (0 until total).filter { wide[it] != 0.toByte() && mask[it] == 0.toByte() }.ifEmpty { (0 until total).toList() }
    val bg = IntArray(3) { c ->
        val hist = IntArray(256); for (i in ring) hist[ch(i, c)]++
        var seen = 0; hist.indices.first { seen += hist[it]; seen * 2 >= ring.size }
    }
    fun off(i: Int) = max(abs(ch(i, 0) - bg[0]), max(abs(ch(i, 1) - bg[1]), abs(ch(i, 2) - bg[2])))
    val inMask = (0 until total).filter { mask[it] != 0.toByte() }
    // เส้นรัศมีรอบบอลลูนทำให้ขอบดูไม่เรียบ ทั้งที่พื้นหลังตัวหนังสือเป็นสีเดียว
    var flat = ring.count { off(it) < 28 } > 0.8 * ring.size || inMask.count { off(it) < 16 } > 0.5 * inMask.size
    // โลโก้หรือเสียงประกอบขนาดใหญ่บนภาพ: ลบแล้วภาพจะเบลอเป็นปื้น จึงคงไว้และวางคำแปลเล็กๆ แทน
    val big = size > 0.08 * min(H.toDouble(), 1.5 * W)
    var logo = big && !flat
    val painted = BooleanArray(total)
    if (flat) {
        val offM = Mat(rh, rw, CvType.CV_8U).also { it.put(0, 0, ByteArray(total) { i -> if (off(i) > 10) 1 else 0 }) }
        val labM = Mat(); val n = Imgproc.connectedComponents(offM, labM, 8, CvType.CV_32S)
        val lab = IntArray(total).also { labM.get(0, 0, it) }
        val all = IntArray(n); val within = IntArray(n); val through = IntArray(n); var coreSize = 0
        for (i in 0 until total) {
            all[lab[i]]++
            if (mask[i] != 0.toByte()) within[lab[i]]++
            if (core[i] != 0.toByte()) { through[lab[i]]++; coreSize++ }
        }
        // ลบเฉพาะชิ้นที่อยู่ในกรอบข้อความ ชิ้นที่ยื่นออกไป (เส้นขอบบอลลูน) เก็บไว้
        val isText = BooleanArray(n) { it > 0 && within[it] > 0.7 * all[it] }
        // ตัวหนังสือที่แตะลายเส้นจะติดเป็นชิ้นเดียวกับภาพ: ถ้าชิ้นนั้นผ่านแกนกลางบรรทัด ให้ลบส่วนที่อยู่ในกรอบด้วย
        val crossing = BooleanArray(n) { it > 0 && through[it] > max(6.0, 0.01 * coreSize) }
        // แต่เก็บพื้นที่ทึบที่หนากว่าเส้นตัวหนังสือไว้ (ผมดำ เสื้อดำ) ภาพจะได้ไม่แหว่งเป็นเหลี่ยม
        val d = (max(9, (size * 0.55).i()) or 1).toDouble()
        val solid = Mat().also { Imgproc.morphologyEx(offM, it, Imgproc.MORPH_OPEN, Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(d, d))) }.bytes()
        fun art(i: Int) = lab[i] > 0 && !isText[lab[i]]
        // ตัวใหญ่ที่วาดติดกับภาพ: กรอบใหญ่จนลบแล้วผมหรือกรอบภาพหายไปด้วย จึงคงไว้แบบโลโก้
        logo = big && inMask.count { art(it) && crossing[lab[it]] } > 0.1 * inMask.count { lab[it] > 0 }
        if (!logo) {
            fun grown(f: (Int) -> Boolean) = Mat(rh, rw, CvType.CV_8U).also { m ->
                m.put(0, 0, ByteArray(total) { if (f(it)) 1 else 0 }); Imgproc.dilate(m, m, k3)
            }.bytes()
            val keep = grown { art(it) && (solid[it] != 0.toByte() || !(crossing[lab[it]] && mask[it] != 0.toByte())) }
            val letters = grown { isText[lab[it]] }
            // ทาเต็มกรอบ (ไม่ใช่แค่ตัวอักษร) ไม่อย่างนั้นขอบตัวอักษรเดิมจะโผล่เป็นรอยจางเมื่อเบราว์เซอร์ย่อภาพ
            for (i in 0 until total) if (mask[i] != 0.toByte() && keep[i] == 0.toByte() || letters[i] != 0.toByte()) {
                painted[i] = true; for (c in 0..2) px[i * 3 + c] = bg[c].toByte()
            }
        }
    } else if (!logo) {  // ข้อความทับลายเส้น: ลบเฉพาะตัวอักษรแล้วเติมพื้นหลัง
        val grayM = Mat().also { Imgproc.cvtColor(roi, it, Imgproc.COLOR_BGR2GRAY) }; val gray = grayM.bytes()
        val picked = Mat(inMask.size, 1, CvType.CV_8U).also { it.put(0, 0, ByteArray(inMask.size) { k -> gray[inMask[k]] }) }
        val t = Imgproc.threshold(picked, Mat(), 0.0, 255.0, Imgproc.THRESH_OTSU); val dark = bg.average() > t
        val ink = Mat(rh, rw, CvType.CV_8U).also { m ->
            m.put(0, 0, ByteArray(total) { val g = gray[it].toInt() and 255; if (mask[it] != 0.toByte() && (if (dark) g < t else g > t)) -1 else 0 })
            Imgproc.dilate(m, m, k3, Point(-1.0, -1.0), max(1, (size / 14).i()))
        }
        roi = Mat().also { Photo.inpaint(roi, ink, it, 3.0, Photo.INPAINT_TELEA) }
        px = roi.bytes(); ink.bytes().forEachIndexed { i, v -> painted[i] = v != 0.toByte() }
    }
    if (logo) flat = false
    // ขยายกรอบข้อความออกไปเท่าที่ยังเป็นพื้นบอลลูนสีเดียวกัน
    var l = (bubble.x0 - X0).i(); var t = (bubble.y0 - Y0).i(); var r = ceil(bubble.x1 - X0).i(); var b = ceil(bubble.y1 - Y0).i()
    fun block(o: Bubble, by: Int, f: (Int) -> Unit) {
        for (y in max(0, (o.y0 - Y0 - by).i()) until min(rh, (o.y1 - Y0 + by).i())) for (x in max(0, (o.x0 - X0 - by).i()) until min(rw, (o.x1 - X0 + by).i())) f(y * rw + x)
    }
    if (flat) {
        val ok = BooleanArray(total) { off(it) < 40 }
        others.forEach { o -> block(o, pad) { ok[it] = false } }  // ห้ามขยายทับข้อความของบอลลูนข้างๆ
        fun col(x: Int) = (t until min(b, rh)).all { ok[it * rw + x] }
        fun row(y: Int) = (l until min(r, rw)).all { ok[y * rw + it] }
        val grow = BooleanArray(4) { true }
        while (grow.any { it }) {
            if (grow[0]) { grow[0] = l > 2 && col(l - 2); if (grow[0]) l-- }
            if (grow[1]) { grow[1] = r < rw - 2 && col(r + 1); if (grow[1]) r++ }
            if (grow[2]) { grow[2] = t > 2 && row(t - 2); if (grow[2]) t-- }
            if (grow[3]) { grow[3] = b < rh - 2 && row(b + 1); if (grow[3]) b++ }
        }
        val m = min(size * 0.2, (r - l) * 0.06).i()
        l += m; r -= m; t += m / 2; b -= m / 2
    }
    var maxPx = min(size * 1.15, 60.0)
    if (logo) {
        maxPx = min(size * 0.3, 40.0)
        // วางคำแปลในที่ว่างใกล้ๆ: ลายเส้นน้อย ไม่ทับข้อความใด และไม่ไกลจากตัวอักษรเดิม
        val lay = layout(text, (r - l).toDouble(), maxPx * 1.5, max(12.0, maxPx))
        val cw = min(rw, (lay.width + maxPx * 0.6).i()); val chh = min(rh, (lay.step * lay.lines.size + maxPx * 0.2).i())
        val gray = Mat().also { Imgproc.cvtColor(roi, it, Imgproc.COLOR_BGR2GRAY) }
        val busy = FloatArray(total).also { a -> Mat().also { Imgproc.Laplacian(gray, it, CvType.CV_32F) }.get(0, 0, a) }
        for (i in 0 until total) busy[i] = min(abs(busy[i]), 255f) + 0.3f * off(i)
        (others + bubble).forEach { o -> block(o, 0) { busy[it] = 1000f } }
        val costM = Mat(rh, rw, CvType.CV_32F).also { it.put(0, 0, busy) }
        Imgproc.boxFilter(costM, costM, -1, Size(cw.toDouble(), chh.toDouble()), Point(0.0, 0.0), true, Core.BORDER_CONSTANT)
        costM.get(0, 0, busy)
        var best = Double.MAX_VALUE; var bx = 0; var by = 0
        for (y in 0..rh - chh) for (x in 0..rw - cw) {
            val far = max(0, max(t - (y + chh), y - b)) + 0.5 * abs(x + cw / 2.0 - (l + r) / 2.0)
            val cost = busy[y * rw + x] + 0.1 * far
            if (cost < best) { best = cost; bx = x; by = y }
        }
        l = bx; t = by; r = l + cw; b = t + chh
    }
    val out = Bitmap.createBitmap(rw, rh, Bitmap.Config.ARGB_8888)
    out.setPixels(IntArray(total) { if (painted[it]) Color.rgb(ch(it, 2), ch(it, 1), ch(it, 0)) else 0 }, 0, rw, 0, 0, rw, rh)
    val lay = layout(text, max(20, r - l).toDouble(), max(12, b - t).toDouble(), max(12.0, maxPx))
    val light = bg.average() < 110
    val fm = lay.paint.fontMetrics; val canvas = Canvas(out)
    lay.paint.apply { strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND; strokeWidth = max(3f, textSize / 5); textAlign = Paint.Align.CENTER }
    // ขอบสีเดียวกับพื้นบอลลูน จึงมองไม่เห็นในบอลลูนปกติ แต่ช่วยให้อ่านออกเมื่ออยู่บนลายเส้น
    val halo = if (flat) Color.rgb(bg[2], bg[1], bg[0]) else if (light) Color.BLACK else Color.WHITE
    for ((style, color) in listOf(Paint.Style.STROKE to halo, Paint.Style.FILL to if (light) Color.WHITE else Color.BLACK)) {
        lay.paint.style = style; lay.paint.color = color
        var y = (t + b) / 2.0 - lay.step * lay.lines.size / 2 + (lay.step - fm.ascent - fm.descent) / 2
        for (line in lay.lines) { canvas.drawText(line, (l + r) / 2f, y.toFloat(), lay.paint); y += lay.step }
    }
    return Patch(X0, Y0, out)
}
