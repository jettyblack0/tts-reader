package app.readaloud

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * 읽는 동안 알림창에 "읽는 중"을 띄워 두는 서비스.
 * 이게 떠 있어야 화면을 끄거나 앱을 내려도 휴대폰이 읽기를 멈추지 않는다.
 */
class TtsService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        TtsEngine.init(this)
        TtsEngine.onStateChange = { main.post { refresh() } }
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "readaloud:reading").apply {
            setReferenceCounted(false)
            acquire(3 * 60 * 60 * 1000L) // 최대 3시간
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ServiceCompat.startForeground(
            this, NOTI_ID, buildNotification(),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
        )
        if (intent?.action == ACTION_STOP) TtsEngine.stop()
        if (!TtsEngine.playing) refresh()
        return START_NOT_STICKY
    }

    private fun refresh() {
        if (TtsEngine.playing) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTI_ID, buildNotification())
        } else {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "읽는 중", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, TtsService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("읽어주기 · 읽는 중")
            .setContentText(TtsEngine.currentText().take(80))
            .setContentIntent(open)
            .addAction(0, "그만 읽기", stop)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .build()
    }

    override fun onDestroy() {
        TtsEngine.onStateChange = null
        try { wake?.release() } catch (_: Exception) {}
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "reading"
        private const val NOTI_ID = 7
        const val ACTION_STOP = "app.readaloud.STOP"

        fun start(ctx: Context, texts: List<String>, rate: Float, pitch: Float, voice: String) {
            TtsEngine.init(ctx)
            TtsEngine.start(texts, rate, pitch, voice)
            ContextCompat.startForegroundService(ctx, Intent(ctx, TtsService::class.java))
        }
    }
}
