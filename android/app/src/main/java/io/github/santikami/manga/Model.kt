package io.github.santikami.manga

import android.app.ActivityManager
import android.content.Context
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** ไฟล์โมเดล: ตรึงรุ่นไว้และตรวจ SHA-256 หลังโหลด */
enum class Model(val label: String, val about: String, val size: Long, private val sha: String, private val revision: String) {
    E4B("แปลดี", "Gemma 4 E4B โหลด 3.5 GB เหมาะกับเครื่องแรม 12 GB ขึ้นไป", 3_486_040_064L,
        "5fe10535721076d52470ace26f54952b1648fbbaf5e56f707e5432a74dc5bd1d", "b36a48015f01c40eb6f973fc4dd3b7e67d1f734e"),
    E2B("เร็ว", "Gemma 4 E2B โหลด 2.5 GB ใช้หน่วยความจำน้อยกว่า", 2_481_831_936L,
        "3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415", "c6a1202a829ddd234650c1adaebfa7215c935c8b");

    companion object {
        /** ตัวที่ผู้ใช้เลือก หรือเลือกให้ตามแรมของเครื่อง */
        fun chosen(c: Context): Model {
            c.getSharedPreferences("app", Context.MODE_PRIVATE).getString("model", null)?.let { n -> entries.find { it.name == n }?.let { return it } }
            val memory = ActivityManager.MemoryInfo().also { c.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
            return if (memory.totalMem > 10_000_000_000) E4B else E2B
        }
    }

    fun file(c: Context) = File(c.getExternalFilesDir(null), "gemma-4-$name-it.litertlm")
    fun ready(c: Context) = (file(c).length() == size).also { if (it) File(file(c).path + ".part").delete() }

    /** โหลดต่อจากที่ค้างได้ */
    fun download(c: Context, stopped: () -> Boolean, progress: (Long) -> Unit) {
        val part = File(file(c).path + ".part")
        if (part.length() > size) part.delete()
        if (part.parentFile!!.usableSpace < size - part.length() + 500_000_000) throw IOException("ที่ว่างในเครื่องไม่พอ ต้องมีอย่างน้อย %.0f GB".format(size / 1e9 + 0.5))
        if (part.length() < size) {
            val http = URL("https://huggingface.co/litert-community/gemma-4-$name-it-litert-lm/resolve/$revision/gemma-4-$name-it.litertlm").openConnection() as HttpURLConnection
            http.connectTimeout = 20_000; http.readTimeout = 30_000
            var at = part.length()
            if (at > 0) http.setRequestProperty("Range", "bytes=$at-")
            try {
                if (http.responseCode == 200) at = 0 else if (http.responseCode != 206) throw IOException("เซิร์ฟเวอร์ตอบ ${http.responseCode}")
                java.io.FileOutputStream(part, at > 0).use { out ->
                    http.inputStream.use { input ->
                        val buf = ByteArray(1 shl 18); var told = 0L
                        while (true) {
                            if (stopped()) return
                            val n = input.read(buf); if (n < 0) break
                            out.write(buf, 0, n); at += n
                            if (at - told > 5_000_000) { told = at; progress(at) }
                        }
                    }
                }
            } finally { http.disconnect() }
        }
        progress(size)
        val digest = MessageDigest.getInstance("SHA-256")
        part.inputStream().use { s -> val buf = ByteArray(1 shl 20); while (true) { val n = s.read(buf); if (n < 0) break; digest.update(buf, 0, n) } }
        if (digest.digest().joinToString("") { "%02x".format(it) } != sha) { part.delete(); throw IOException("ไฟล์โมเดลไม่สมบูรณ์ กดโหลดใหม่อีกครั้ง") }
        if (!part.renameTo(file(c))) throw IOException("บันทึกไฟล์โมเดลไม่ได้")
    }
}
