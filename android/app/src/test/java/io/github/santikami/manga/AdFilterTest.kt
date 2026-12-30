package io.github.santikami.manga

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** ตอบคำถามจาก tests/ads.py ซึ่งเทียบคำตอบกับ adblock-rust */
class AdFilterTest {
    @Test fun answers() {
        val dir = File(System.getenv("ADS_DIR") ?: ""); assumeTrue(File(dir, "ask.tsv").exists())
        val t = System.currentTimeMillis(); val f = AdFilter(File(dir, "lists.txt").readLines().map { File(it).readText() }); val t1 = System.currentTimeMillis()
        val kinds = mapOf("script" to AdFilter.SCRIPT, "image" to AdFilter.IMAGE, "stylesheet" to AdFilter.STYLE, "xmlhttprequest" to AdFilter.XHR, "sub_frame" to AdFilter.FRAME, "font" to AdFilter.FONT, "media" to AdFilter.MEDIA)
        val out = File(dir, "ask.tsv").readLines().map { val p = it.split('\t')
            if (p[0] == "hide") f.hide(p[1], p[2].split(' ').filter(String::isNotEmpty), p[3].split(' ').filter(String::isNotEmpty)).toSortedSet().joinToString("\u0001")
            else if (f.blocks(p[1], p[2], kinds.getValue(p[0]))) "1" else "0" }
        File(dir, "answer.txt").writeText(out.joinToString("\n"))
        File(dir, "time.txt").writeText("${f.size} rules, load ${t1 - t} ms, ${out.size} questions ${System.currentTimeMillis() - t1} ms")
    }
}
