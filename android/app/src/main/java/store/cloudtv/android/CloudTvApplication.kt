package store.cloudtv.android

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging

/**
 * Notification bootstrap is deliberately independent of catalogue, player and Compose UI.
 * It becomes active automatically when google-services.json is supplied for this app.
 */
class CloudTvApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()

        // During the one-time Firebase project setup, the config file may not exist yet.
        // In that state the rest of Cloud TV must continue to run normally.
        val firebaseApp = runCatching { FirebaseApp.initializeApp(this) }.getOrNull()
        if (firebaseApp != null) {
            runCatching {
                FirebaseMessaging.getInstance().subscribeToTopic("cloudtv_all")
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Cloud TV updates",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "New movies, series, live TV and Cloud TV announcements"
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_ID = "cloudtv_updates"
    }
}
