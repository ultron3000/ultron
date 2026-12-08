package store.cloudtv.android

import android.app.PendingIntent
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.messaging.FirebaseMessaging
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
        getSharedPreferences("cloudtv_notifications", MODE_PRIVATE)
            .edit()
            .putString("fcm_token_last4", token.takeLast(4))
            .putLong("fcm_token_updated_at", System.currentTimeMillis())
            .apply()

        FirebaseMessaging.getInstance().subscribeToTopic(TOPIC)
            .addOnCompleteListener { task ->
                getSharedPreferences("cloudtv_notifications", MODE_PRIVATE)
                    .edit()
                    .putBoolean("topic_subscribed", task.isSuccessful)
                    .putLong("topic_subscription_checked_at", System.currentTimeMillis())
                    .putString("topic_subscription_error", task.exception?.message.orEmpty())
                    .apply()
                if (task.isSuccessful) {
                    Log.i(TAG, "New FCM token subscribed to $TOPIC")
                } else {
                    Log.e(TAG, "Could not subscribe new FCM token to $TOPIC", task.exception)
                }
            }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val data = message.data
        Log.i(TAG, "FCM message received; messageId=${message.messageId}, keys=${data.keys}")
        val title = data["title"]?.takeIf { it.isNotBlank() }
            ?: message.notification?.title
            ?: "Cloud TV"
        val body = data["body"]?.takeIf { it.isNotBlank() }
            ?: message.notification?.body
            ?: "There is something new to explore."
        val link = data["link"]?.takeIf { it.startsWith("https://") }
        val campaignId = data["campaignId"].orEmpty()
        val contentId = data["contentId"].orEmpty()

        // Use an Activity PendingIntent: Android launches Cloud TV directly on tap,
        // even when the app process is not running. A website destination is not required.
        val tapIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(CloudTvNotificationClickReceiver.EXTRA_CAMPAIGN_ID, campaignId)
            putExtra(CloudTvNotificationClickReceiver.EXTRA_CONTENT_ID, contentId)
        }
        val notificationId = nextNotificationId()
        val pendingIntent = PendingIntent.getActivity(
            this,
            notificationId,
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

        try {
            NotificationManagerCompat.from(this).notify(notificationId, notification)
            Log.i(TAG, "Displayed Cloud TV notification: campaignId=$campaignId")
        } catch (error: SecurityException) {
            Log.e(TAG, "Notification permission is not granted; cannot display push", error)
        } catch (error: Exception) {
            Log.e(TAG, "Could not display Cloud TV push notification", error)
        }

        runCatching {
            val analytics = FirebaseAnalytics.getInstance(this)
            analytics.logEvent("cloudtv_notification_received", android.os.Bundle().apply {
                putString("campaign_id", campaignId)
                putString("content_id", contentId)
            })
        }.onFailure { Log.w(TAG, "Could not record push-received analytics", it) }
    }

    private fun nextNotificationId(): Int = notificationCounter.incrementAndGet()

    companion object {
        private const val TAG = "CloudTVPush"
        private const val TOPIC = "cloudtv_all"
        private val notificationCounter = AtomicInteger(1000)
    }
}
