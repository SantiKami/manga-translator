package io.github.santikami.manga

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.security.MessageDigest

/** คำแปลที่เก็บไว้: ภาพละไฟล์ และข้อความหน้าเว็บในฐานข้อมูล */
class Saved(context: Context, space: String = "") {
    val pages = File(context.filesDir, "pages$space").apply { mkdirs() }
    private val db = SQLiteDatabase.openOrCreateDatabase(File(context.filesDir, "text$space.db"), null).apply { execSQL("create table if not exists t(k text primary key, v text, at integer)") }

    fun key(data: ByteArray, tag: String) = MessageDigest.getInstance("SHA-256").run { update(data); digest(tag.toByteArray()) }.joinToString("") { "%02x".format(it) }
    fun text(key: String): String? = db.rawQuery("select v from t where k=?", arrayOf(key)).use { if (it.moveToFirst()) it.getString(0) else null }
    fun put(key: String, text: String) {
        db.insertWithOnConflict("t", null, ContentValues().apply { put("k", key); put("v", text); put("at", System.currentTimeMillis()) }, SQLiteDatabase.CONFLICT_REPLACE)
    }
    fun count() = (pages.list()?.size ?: 0) to db.rawQuery("select count(*) from t", null).use { it.moveToFirst(); it.getInt(0) }

    /** ลบคำแปลที่เก็บไว้ก่อนเวลา before */
    fun forget(before: Long) {
        pages.listFiles()?.forEach { if (it.lastModified() < before) it.delete() }
        db.delete("t", "at < ?", arrayOf(before.toString()))
    }
}
