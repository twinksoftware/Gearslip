package app.seb3thehacker.gearslip.speech

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import app.seb3thehacker.gearslip.GearslipLog
import app.seb3thehacker.gearslip.R

/**
 * Lets Gearslip hear the driver through the phone's microphone on a CarPlay drive, with the phone
 * locked or showing another app. Android gives an app in the background silence unless a running
 * service claims the microphone. [app.seb3thehacker.gearslip.audio.AudioCaptureService] does so,
 * but it doesn't run when the music goes through Shizuku or Bluetooth. This service records
 * nothing itself.
 *
 * Android allows the claim only while Gearslip is on screen. So it's made as the connection starts,
 * and again each time Gearslip is opened if it was refused.
 */
class MicKeepAlive : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.mic_keep_alive_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(getString(R.string.mic_keep_alive_title))
            .setOngoing(true)
            .build()
        runCatching {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        }.onSuccess {
            running = true
            GearslipLog.i("mic keep-alive: running")
        }.onFailure {
            refused(it)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "gearslip_microphone"
        private const val NOTIFICATION_ID = 46

        /** How long a car that went away may take to come back: Android could refuse a new claim mid-drive. */
        private const val CAR_GONE_MS = 2 * 60_000L

        private val main = Handler(Looper.getMainLooper())

        // Main thread only, all three.
        private var wanted = false
        private var running = false
        private var letGo: Runnable? = null

        /** A CarPlay car is connecting or connected. */
        fun hold(context: Context) {
            val app = context.applicationContext
            main.post {
                keep()
                wanted = true
                begin(app)
            }
        }

        /** Gearslip is on screen, or was just given the microphone permission: claim it if a car needs it. */
        fun retry(context: Context) {
            val app = context.applicationContext
            main.post { if (wanted) begin(app) }
        }

        /** The car went away and may come back. */
        fun releaseSoon(context: Context) {
            val app = context.applicationContext
            main.post {
                if (!wanted) return@post
                keep()
                letGo = Runnable { end(app) }.also { main.postDelayed(it, CAR_GONE_MS) }
            }
        }

        fun release(context: Context) {
            val app = context.applicationContext
            main.post { end(app) }
        }

        private fun keep() {
            letGo?.let(main::removeCallbacks)
            letGo = null
        }

        private fun end(app: Context) {
            keep()
            wanted = false
            // Cleared here, not only in onDestroy: a hold right after this one must not be skipped.
            running = false
            app.stopService(Intent(app, MicKeepAlive::class.java))
        }

        private fun begin(app: Context) {
            if (running) return
            // Without the permission Android throws on the claim.
            if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
            // Not startForegroundService: it crashes an app that is then refused or stopped too
            // soon, and only helps from the background, where the claim is refused anyway.
            runCatching { app.startService(Intent(app, MicKeepAlive::class.java)) }.onFailure(::refused)
        }

        private fun refused(why: Throwable) {
            GearslipLog.w("mic keep-alive: refused, so the phone's microphone may be silent until Gearslip is opened - ${why.message}")
        }
    }
}
