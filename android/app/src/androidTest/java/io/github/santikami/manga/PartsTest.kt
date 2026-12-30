package io.github.santikami.manga

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** ส่วนที่ไม่ต้องใช้โมเดล */
@RunWith(AndroidJUnit4::class)
class PartsTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun marks() {
        assertEquals("<1>หมา</1>ดื่มน้ำที่<2>สวน</2>", placeMarks("[1=หมา | 2=สวน] หมาดื่มน้ำที่สวน", listOf("1" to "犬", "2" to "公園")))
        assertEquals("ดู<1>[1]</1>", placeMarks("ดู[1]", listOf("1" to "[1]")))
        assertEquals("ไม่มีคำนั้น", placeMarks("[1=หมา] ไม่มีคำนั้น", listOf("1" to "犬")))
    }

    @Test fun saved() {
        val s = Saved(app, "-parts"); s.forget(Long.MAX_VALUE)
        val old = File(s.pages, "old.json").apply { writeText("[]"); setLastModified(System.currentTimeMillis() - 10 * 86400_000L) }; File(s.pages, "new.json").writeText("[]")
        s.put("a", "ก"); assertEquals("ก", s.text("a")); assertNull(s.text("b")); assertEquals(2 to 1, s.count())
        s.forget(System.currentTimeMillis() - 7 * 86400_000L); assertEquals(1 to 1, s.count()); assertTrue(!old.exists())
        s.forget(System.currentTimeMillis() + 1000); assertEquals(0 to 0, s.count())
    }

    @Test fun update() {
        val api = "http://127.0.0.1:8795"
        assertNull(Update.check("9.9.9", api)); assertNull(Update.check("10.0.0", api))
        val u = Update.check("0.1.5", api)!!; assertEquals("9.9.9", u.version); var last = 0
        assertEquals(700_000, u.download(app) { last = it }.length()); assertEquals(100, last)
        assertTrue(runCatching { Update("9.9.9", "$api/app.apk", "00").download(app) {} }.exceptionOrNull()!!.message!!.contains("ไม่ตรง")); assertTrue(!File(app.cacheDir, "update.apk").exists())
    }
}
