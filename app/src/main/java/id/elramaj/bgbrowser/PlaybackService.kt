package id.elramaj.bgbrowser

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media.app.NotificationCompat.MediaStyle

/**
 * Foreground service yang bikin Android nggak membunuh aplikasi waktu layar mati.
 *
 * - Notifikasi media: Prev / Play-Pause / Next / Stop + seek bar + thumbnail
 *   (juga muncul di lock screen)
 * - MediaSession: kontrol dari earphone, headset Bluetooth, smartwatch, mobil
 * - Audio focus TIDAK diatur di sini: WebView (Chromium) sudah mengaturnya sendiri.
 *   Kalau service ikut minta audio focus, keduanya rebutan dan video malah ke-pause terus.
 * - Pause otomatis saat earphone dicabut / Bluetooth putus
 * - WakeLock + WifiLock hanya selama media diputar
 */
class PlaybackService : Service() {

    private val main = Handler(Looper.getMainLooper())
    private val bridgeListener: () -> Unit = { refresh() }

    private lateinit var session: MediaSessionCompat
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()

        session = MediaSessionCompat(this, "BgBrowser").apply {
            setCallback(sessionCallback)
            setSessionActivity(openAppIntent())
            isActive = true
        }

        ContextCompat.registerReceiver(
            this, noisyReceiver,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        PlayerBridge.addListener(bridgeListener)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Tombol notifikasi: service sudah foreground, cukup jalankan aksinya
        when (intent?.action) {
            ACTION_TOGGLE -> { userToggle(); return START_NOT_STICKY }
            ACTION_NEXT -> { PlayerBridge.next(); return START_NOT_STICKY }
            ACTION_PREV -> { PlayerBridge.previous(); return START_NOT_STICKY }
            ACTION_STOP -> { stopPlayback(); return START_NOT_STICKY }
        }

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else 0
        ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(), type)
        refresh()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        PlayerBridge.removeListener(bridgeListener)
        runCatching { unregisterReceiver(noisyReceiver) }
        releaseLocks()
        session.isActive = false
        session.release()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    // ================================================================ kontrol

    private val sessionCallback = object : MediaSessionCompat.Callback() {
        override fun onPlay() = PlayerBridge.play()
        override fun onPause() = PlayerBridge.pause()
        override fun onSkipToNext() = PlayerBridge.next()
        override fun onSkipToPrevious() = PlayerBridge.previous()
        override fun onSeekTo(pos: Long) = PlayerBridge.seekTo(pos)
        override fun onFastForward() = PlayerBridge.seekTo(PlayerBridge.currentPositionMs() + 10_000)
        override fun onRewind() = PlayerBridge.seekTo((PlayerBridge.currentPositionMs() - 10_000).coerceAtLeast(0))
        override fun onStop() = stopPlayback()
        override fun onCustomAction(action: String?, extras: Bundle?) {
            if (action == CUSTOM_STOP) stopPlayback()
        }
    }

    private fun userToggle() = PlayerBridge.toggle()

    private fun stopPlayback() {
        PlayerBridge.pause()
        stopSelf()
    }

    /** Earphone dicabut / Bluetooth putus → pause, biar suara nggak tiba-tiba keluar dari speaker. */
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                PlayerBridge.pause()
            }
        }
    }

    // ================================================================ notifikasi & session

    private fun refresh() {
        val b = PlayerBridge
        val playing = b.isPlaying

        if (playing) {
            acquireLocks()
        } else {
            releaseLocks()
        }

        var actions = PlaybackStateCompat.ACTION_PLAY or PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or PlaybackStateCompat.ACTION_STOP or
            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
        if (b.durationMs > 0) {
            actions = actions or PlaybackStateCompat.ACTION_SEEK_TO or
                PlaybackStateCompat.ACTION_FAST_FORWARD or PlaybackStateCompat.ACTION_REWIND
        }

        session.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(actions)
                .setState(
                    if (playing) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED,
                    b.positionMs,
                    if (playing) b.rate else 0f,
                    if (b.positionUpdatedAt > 0) b.positionUpdatedAt else android.os.SystemClock.elapsedRealtime(),
                )
                // Android 13+ bikin tombol dari session → Stop perlu jadi custom action
                .addCustomAction(
                    PlaybackStateCompat.CustomAction.Builder(
                        CUSTOM_STOP, getString(R.string.action_stop), R.drawable.ic_close,
                    ).build()
                )
                .build()
        )

        val meta = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, displayTitle())
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, b.artist)
            .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, displayTitle())
            .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, b.artist)
        if (b.durationMs > 0) meta.putLong(MediaMetadataCompat.METADATA_KEY_DURATION, b.durationMs)
        b.artwork?.let {
            meta.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, it)
            meta.putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, it)
        }
        session.setMetadata(meta.build())

        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification())
    }

    private fun displayTitle() = PlayerBridge.title.ifBlank { getString(R.string.app_name) }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun serviceIntent(action: String, requestCode: Int): PendingIntent = PendingIntent.getService(
        this, requestCode,
        Intent(this, PlaybackService::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun buildNotification(): Notification {
        val playing = PlayerBridge.isPlaying
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setLargeIcon(PlayerBridge.artwork)
            .setContentTitle(displayTitle())
            .setContentText(PlayerBridge.artist.ifBlank {
                getString(if (playing) R.string.status_playing else R.string.status_paused)
            })
            .setContentIntent(openAppIntent())
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(R.drawable.ic_prev, getString(R.string.action_prev), serviceIntent(ACTION_PREV, 3))
            .addAction(
                if (playing) R.drawable.ic_pause else R.drawable.ic_play,
                getString(if (playing) R.string.action_pause else R.string.action_play),
                serviceIntent(ACTION_TOGGLE, 1),
            )
            .addAction(R.drawable.ic_next, getString(R.string.action_next), serviceIntent(ACTION_NEXT, 4))
            .addAction(R.drawable.ic_close, getString(R.string.action_stop), serviceIntent(ACTION_STOP, 2))
            .setStyle(
                MediaStyle()
                    .setMediaSession(session.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW,
            ).apply { setShowBadge(false) }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    // ================================================================ locks

    private fun acquireLocks() {
        if (wakeLock?.isHeld != true) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BgBrowser::playback")
                .apply {
                    setReferenceCounted(false)
                    acquire(6 * 60 * 60 * 1000L) // maksimal 6 jam sekali putar
                }
        }
        if (wifiLock?.isHeld != true) {
            @Suppress("DEPRECATION")
            wifiLock = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "BgBrowser::wifi")
                .apply {
                    setReferenceCounted(false)
                    acquire()
                }
        }
    }

    private fun releaseLocks() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wifiLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        wifiLock = null
    }

    companion object {
        private const val CHANNEL_ID = "playback"
        private const val NOTIF_ID = 1001
        private const val ACTION_TOGGLE = "id.elramaj.bgbrowser.TOGGLE"
        private const val ACTION_NEXT = "id.elramaj.bgbrowser.NEXT"
        private const val ACTION_PREV = "id.elramaj.bgbrowser.PREV"
        private const val ACTION_STOP = "id.elramaj.bgbrowser.STOP"
        private const val CUSTOM_STOP = "stop"

        /** Panggil hanya saat aplikasi lagi di depan (aturan Android 12+). */
        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, PlaybackService::class.java))
            } catch (_: Exception) {
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PlaybackService::class.java))
        }
    }
}
