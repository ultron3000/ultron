package store.cloudtv.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import com.google.firebase.analytics.FirebaseAnalytics

/** Records the notification tap separately from the subsequent tracked-link visit. */
class CloudTvNotificationClickReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val campaignId = intent.getStringExtra(EXTRA_CAMPAIGN_ID).orEmpty()
        val contentId = intent.getStringExtra(EXTRA_CONTENT_ID).orEmpty()
        runCatching {
            FirebaseAnalytics.getInstance(context).logEvent("cloudtv_notification_open", Bundle().apply {
                putString("campaign_id", campaignId)
                putString("content_id", contentId)
            })
        }
        val link = intent.getStringExtra(EXTRA_LINK)
        val destination = if (!link.isNullOrBlank() && link.startsWith("https://")) {
            Intent(Intent.ACTION_VIEW, Uri.parse(link))
        } else {
            Intent(context, MainActivity::class.java)
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        runCatching { context.startActivity(destination) }
    }

    companion object {
        const val EXTRA_LINK = "cloudtv.notification.link"
        const val EXTRA_CAMPAIGN_ID = "cloudtv.notification.campaign_id"
        const val EXTRA_CONTENT_ID = "cloudtv.notification.content_id"
    }
}
