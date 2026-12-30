package io.github.santikami.manga

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

private const val ASSET = "manga-translator.apk"

/** อัปเดตจาก GitHub Release เดียวกับโปรแกรมบนคอม ระบบจะถามผู้ใช้ก่อนติดตั้ง และรับเฉพาะ APK ที่เซ็นด้วยกุญแจเดิม */
class Update(val version: String, private val url: String, private val sha: String) {
    fun download(context: Context, progress: (Int) -> Unit): File {
        val file = File(context.cacheDir, "update.apk"); val digest = MessageDigest.getInstance("SHA-256")
        val http = URL(url).openConnection() as HttpURLConnection; http.connectTimeout = 20_000; http.readTimeout = 30_000
        try {
            if (http.responseCode != 200) throw IOException("เซิร์ฟเวอร์ตอบ ${http.responseCode}")
            val all = http.contentLengthLong; var at = 0L; var told = -1
            http.inputStream.use { input -> file.outputStream().use { out ->
                val buf = ByteArray(1 shl 17)
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    out.write(buf, 0, n); digest.update(buf, 0, n); at += n
                    val p = if (all > 0) (at * 100 / all).toInt() else 0; if (p != told) { told = p; progress(p) }
                }
            } }
        } finally { http.disconnect() }
        if (digest.digest().joinToString("") { "%02x".format(it) } != sha) { file.delete(); throw IOException("ไฟล์อัปเดตไม่ตรงกับที่ประกาศไว้") }
        return file
    }

    fun install(context: Context, file: File) {
        val installer = context.packageManager.packageInstaller
        val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(context.packageName) })
        installer.openSession(id).use { s ->
            s.openWrite("app", 0, file.length()).use { out -> file.inputStream().use { it.copyTo(out) }; s.fsync(out) }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            s.commit(PendingIntent.getBroadcast(context, id, Intent(context, Result::class.java), flags).intentSender)
        }
        file.delete()
    }

    class Result : BroadcastReceiver() {
        @Suppress("DEPRECATION")
        override fun onReceive(context: Context, intent: Intent) {
            val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            else Log.i("manga", "install $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        }
    }

    companion object {
        fun parse(v: String): List<Int>? = Regex("v?(\\d+)\\.(\\d+)\\.(\\d+)").matchEntire(v.trim())?.groupValues?.drop(1)?.map { it.toInt() }

        /** เวอร์ชันใหม่กว่าที่ใช้อยู่ หรือ null */
        fun check(now: String, api: String = "https://api.github.com"): Update? {
            val http = URL("$api/repos/SantiKami/manga-translator/releases/latest").openConnection() as HttpURLConnection
            http.connectTimeout = 15_000; http.readTimeout = 15_000; http.setRequestProperty("Accept", "application/vnd.github+json")
            val r = try {
                if (http.responseCode == 404) return null
                if (http.responseCode != 200) throw IOException("เซิร์ฟเวอร์ตอบ ${http.responseCode}")
                JSONObject(http.inputStream.use { it.readBytes() }.decodeToString())
            } finally { http.disconnect() }
            val tag = r.getString("tag_name"); val new = parse(tag) ?: return null; val old = parse(now) ?: return null
            if (compareValuesBy(new, old, { it[0] }, { it[1] }, { it[2] }) <= 0) return null
            val assets = r.getJSONArray("assets")
            val a = (0 until assets.length()).map { assets.getJSONObject(it) }.find { it.getString("name") == ASSET } ?: return null  // รุ่นที่ออกเฉพาะบนคอม
            val sha = a.optString("digest"); if (!sha.startsWith("sha256:")) throw IOException("release ไม่มีค่า SHA-256")
            return Update(tag.removePrefix("v"), a.getString("browser_download_url"), sha.substring(7))
        }
    }
}
