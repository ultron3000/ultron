package store.cloudtv.android

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import java.util.concurrent.atomic.AtomicInteger

/**
 * Kept separate from MainActivity so app redesigns and player changes cannot break push delivery.
 * Messages carry stable content IDs and tracked HTTPS destinations, not UI screen coordinates.
 */
class CloudTvMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        // Topic subscription is the initial broadcast audience mechanism. FCM owns token rotation.
        runCatching { com.google.firebase.messaging.FirebaseMessaging.getInstance().subscribeToTopic("cloudtv_all") }
        getSharedPreferences("cloudtv_notifications", MODE_PRIVATE)
            .edit()
            .putString("fcm_token_last4", token.takeLast(4))
            .putLong("fcm_token_updated_at", System.currentTimeMillis())
            .apply()
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val data = message.data
        val title = data["title"]?.takeIf { it.isNotBlank() }
            ?: message.notification?.title
            ?: "Cloud TV"
        val body = data["body"]?.takeIf { it.isNotBlank() }
            ?: message.notification?.body
            ?: "There is something new to explore."
        val link = data["link"]?.takeIf { it.startsWith("https://") }
        val campaignId = data["campaignId"].orEmpty()
        val contentId = data["contentId"].orEmpty()

        val tapIntent = Intent(this, CloudTvNotificationClickReceiver::class.java).apply {
            putExtra(CloudTvNotificationClickReceiver.EXTRA_LINK, link)
            putExtra(CloudTvNotificationClickReceiver.EXTRA_CAMPAIGN_ID, campaignId)
            putExtra(CloudTvNotificationClickReceiver.EXTRA_CONTENT_ID, contentId)
        }
        val pendingIntent = PendingIntent.getBroadcast(
            this,
            nextNotificationId(),
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, CloudTvApplication.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        runCatching {
            NotificationManagerCompat.from(this).notify(nextNotificationId(), notification)
        }

        runCatching {
            val analytics = FirebaseAnalytics.getInstance(this)
            analytics.logEvent("cloudtv_notification_received", android.os.Bundle().apply {
                putString("campaign_id", campaignId)
                putString("content_id", contentId)
            })
        }
    }

    private fun nextNotificationId(): Int = notificationCounter.incrementAndGet()

    companion object {
        private val notificationCounter = AtomicInteger(1000)
    }
}
