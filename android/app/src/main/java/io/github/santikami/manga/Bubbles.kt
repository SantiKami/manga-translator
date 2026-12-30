package io.github.santikami.manga

import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.imgproc.Imgproc
import kotlin.math.max
import kotlin.math.min

/** ข้อความหนึ่งบรรทัดจาก OCR; quad = มุมทั้งสี่ตามแนวเอียงของตัวหนังสือ */
class Line(val x0: Double, val y0: Double, val x1: Double, val y1: Double, val text: String, val quad: Array<Point>) {
    val vertical get() = y1 - y0 > 1.8 * (x1 - x0) && text.length > 1
    val size get() = if (vertical) x1 - x0 else y1 - y0
}

class Bubble(val lines: List<Line>, val text: String) {
    val x0 = lines.minOf { it.x0 }; val y0 = lines.minOf { it.y0 }
    val x1 = lines.maxOf { it.x1 }; val y1 = lines.maxOf { it.y1 }
}

private val CJK = Regex("[\\u3040-\\u30ff\\u3400-\\u9fff]")
private val LINK = Regex("https?://|www\\.|\\.(com|net|org)\\b", RegexOption.IGNORE_CASE)

/** เรียงบนลงล่าง โดยชิ้นที่สูงใกล้กันถือเป็นแถวเดียวแล้วเรียงตาม cx */
private fun <T> inRows(items: List<T>, tolerance: Double, cy: (T) -> Double, cx: (T) -> Double): List<T> {
    val rows = mutableListOf<MutableList<T>>()
    for (it in items.sortedBy(cy)) {
        if (rows.isNotEmpty() && cy(it) - cy(rows.last()[0]) < tolerance) rows.last() += it else rows += mutableListOf(it)
    }
    return rows.flatMap { it.sortedBy(cx) }
}

/** รวมบรรทัดที่อยู่ชิดกันและขนาดใกล้กันเป็นบอลลูนเดียว แล้วเรียงตามลำดับการอ่าน (กติกาเดียวกับ app/engine.py) */
fun group(all: List<Line>, w: Int, h: Int, rtl: Boolean = true): List<Bubble> {
    // จุดหรือขีดของตัวอักษรใหญ่ที่ OCR อ่านซ้ำเป็นข้อความเล็กข้างในตัวมันเอง
    val lines = all.filter { a ->
        all.none { b ->
            a.size < 0.4 * b.size && MatOfPoint2f(*b.quad).let { q ->
                listOf(Point(a.x0, a.y0), Point(a.x1, a.y0), Point(a.x1, a.y1), Point(a.x0, a.y1))
                    .all { Imgproc.pointPolygonTest(q, it, true) > -0.05 * b.size }
            }
        }
    }
    val parent = IntArray(lines.size) { it }
    fun find(i: Int): Int { var k = i; while (parent[k] != k) k = parent[k]; return k }
    for (i in lines.indices) for (j in 0 until i) {
        val a = lines[i]; val b = lines[j]
        val s = min(a.size, b.size)
        if (a.vertical != b.vertical || max(a.size, b.size) > 1.7 * s) continue
        val gx = max(a.x0, b.x0) - min(a.x1, b.x1); val gy = max(a.y0, b.y0) - min(a.y1, b.y1)
        val across = if (a.vertical) gx else gy; val along = if (a.vertical) gy else gx
        if (across < 0.8 * s && along < -0.3 * s || across < -0.6 * s && along < (if (a.vertical) 0.6 else 0.3) * s) parent[find(i)] = find(j)
    }
    val out = lines.indices.groupBy(::find).values.mapNotNull { ids ->
        val g = ids.map { lines[it] }.let { g ->
            if (g[0].vertical) g.sortedBy { -it.x1 } else inRows(g, 0.5 * g[0].size, { (it.y0 + it.y1) / 2 }, { it.x0 })
        }
        val joined = g.joinToString("") { it.text }
        val text = (if (CJK.containsMatchIn(joined)) joined else g.joinToString(" ") { it.text }).replace(Regex("(\\w)- (\\w)"), "$1$2")
        if (text.count { it.isLetter() } < 2 || LINK.containsMatchIn(text)) null else Bubble(g, text)
    }
    return inRows(out, if (h < 2.2 * w) h / 10.0 else 1.0, { (it.y0 + it.y1) / 2 }, { (if (rtl) -1 else 1) * (it.x0 + it.x1) })
}
