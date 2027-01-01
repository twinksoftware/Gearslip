package app.seb3thehacker.gearslip.applecar

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import app.seb3thehacker.gearslip.GearslipActivity
import app.seb3thehacker.gearslip.GearslipLog
import app.seb3thehacker.gearslip.R

/**
 * Tells the driver a CarPlay car is calling when Gearslip can't answer by itself: a permission is
 * missing, or Android won't let Gearslip open for a car it doesn't manage yet.
 */
object CarCallNotice {
    /** On the activity's intent when the notice is tapped, with the car's address as an extra. */
    const val ACTION_ANSWER = "app.seb3thehacker.gearslip.ANSWER_CAR"

    private const val CHANNEL = "carplay_call"
    private const val ID = 4_300

    /** False when notifications are off, so the caller can ask some other way. */
    fun show(
        context: Context,
        address: String,
        needsPermission: Boolean,
    ): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        if (!manager.areNotificationsEnabled()) {
            GearslipLog.w("a CarPlay car is calling, but notifications are off")
            return false
        }
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.apple_notice_channel), NotificationManager.IMPORTANCE_HIGH),
        )
        val open =
            app.seb3thehacker.gearslip.wireless.WirelessAuto.sign(context, Intent(context, GearslipActivity::class.java))
                .setAction(ACTION_ANSWER)
                .putExtra(app.seb3thehacker.gearslip.wireless.WirelessAuto.EXTRA_ADDRESS, address)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val notification =
            Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentTitle(context.getString(R.string.apple_notice_title))
                .setContentText(context.getString(if (needsPermission) R.string.apple_notice_permission else R.string.apple_notice_connect))
                .setContentIntent(
                    PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
                ).setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .build()
        return runCatching { manager.notify(ID, notification) }.isSuccess
    }

    fun clear(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(ID)
    }
}
