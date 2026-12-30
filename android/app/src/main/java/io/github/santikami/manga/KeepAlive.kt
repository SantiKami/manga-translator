package io.github.santikami.manga

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log

/** แจ้งเตือนค้างไว้ระหว่างที่โมเดลอยู่ในหน่วยความจำ Android จะได้ไม่ปิดแอพเป็นตัวแรกๆ เมื่อสลับไปแอพอื่น */
class KeepAlive : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("model", "เก็บโมเดลไว้ในหน่วยความจำ", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val free = PendingIntent.getService(this, 1, Intent(this, KeepAlive::class.java).setAction(FREE), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "model").setSmallIcon(R.drawable.icon_small).setContentTitle("พร้อมแปลต่อ").setContentText("โมเดล AI ยังอยู่ในหน่วยความจำ ปัดแอพทิ้งเมื่อเลิกใช้")
            .setContentIntent(open).setOngoing(true).setShowWhen(false).addAction(Notification.Action.Builder(null, "คืนหน่วยความจำ", free).build()).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(1, n)
        if (intent?.action == FREE) { onFree?.invoke(); stopSelf() }
        return START_NOT_STICKY  // ถ้าแอพถูกปิดไปแล้ว โมเดลก็ไม่อยู่ ไม่ต้องเปิดบริการกลับมา
    }

    override fun onTaskRemoved(intent: Intent?) { onFree?.invoke(); stopSelf() }
    override fun onDestroy() { on = false; super.onDestroy() }

    companion object {
        private const val FREE = "free"
        internal var onFree: (() -> Unit)? = null  // เอาโมเดลออก
        private var on = false

        /** เรียกตอนแอพอยู่หน้าจอเท่านั้น Android ไม่ให้เริ่มจากเบื้องหลัง */
        fun start(c: Context) {
            if (on) return
            runCatching { c.startForegroundService(Intent(c, KeepAlive::class.java)); on = true }.onFailure { Log.w("manga", "keep alive", it) }
        }
        fun stop(c: Context) { c.stopService(Intent(c, KeepAlive::class.java)) }
    }
}
