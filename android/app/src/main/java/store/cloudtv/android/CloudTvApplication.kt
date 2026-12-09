package store.cloudtv.android

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.crashlytics.FirebaseCrashlytics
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
        val firebaseApp = FirebaseApp.getApps(this).firstOrNull()
            ?: runCatching { FirebaseApp.initializeApp(this) }.getOrNull()
        if (firebaseApp != null) {
            configureCrashReporting()
            ensureCloudTvTopicSubscription()
        } else {
            Log.w(TAG, "Firebase is not configured; push subscription skipped")
        }
    }

    /**
     * Add safe environment metadata to every Crashlytics report.
     * No account identifiers, search terms, or personal content are collected here.
     */
    private fun configureCrashReporting() {
        runCatching {
            FirebaseCrashlytics.getInstance().apply {
                setCrashlyticsCollectionEnabled(true)
                setCustomKey("app_package", packageName)
                setCustomKey("distribution", if (BuildConfig.PLAY_STORE) "play_store" else "direct_apk")
                setCustomKey("app_version", BuildConfig.VERSION_NAME)
                setCustomKey("android_sdk", Build.VERSION.SDK_INT)
                log("Cloud TV process started")
            }
        }.onFailure { error ->
            Log.w(TAG, "Crash reporting initialization could not be completed", error)
        }
    }

    /**
     * Subscribe using the current FCM token on every app process start.
     * This repairs installs where onNewToken ran before the topic subscription was added,
     * and retries automatically on the next launch if Firebase was temporarily unavailable.
     */
    private fun ensureCloudTvTopicSubscription() {
        runCatching {
            FirebaseMessaging.getInstance().token
                .addOnSuccessListener { token ->
                    getSharedPreferences("cloudtv_notifications", MODE_PRIVATE)
                        .edit()
                        .putString("fcm_token_last4", token.takeLast(4))
                        .putLong("fcm_token_updated_at", System.currentTimeMillis())
                        .apply()

                    FirebaseMessaging.getInstance().subscribeToTopic(TOPIC)
                        .addOnCompleteListener { task ->
                            val prefs = getSharedPreferences("cloudtv_notifications", MODE_PRIVATE)
                            prefs.edit()
                                .putBoolean("topic_subscribed", task.isSuccessful)
                                .putLong("topic_subscription_checked_at", System.currentTimeMillis())
                                .putString("topic_subscription_error", task.exception?.message.orEmpty())
                                .apply()
                            if (task.isSuccessful) {
                                Log.i(TAG, "FCM topic subscription confirmed: $TOPIC")
                            } else {
                                Log.e(TAG, "FCM topic subscription failed: $TOPIC", task.exception)
                            }
                        }
                }
                .addOnFailureListener { error ->
                    Log.e(TAG, "Could not obtain FCM registration token", error)
                    getSharedPreferences("cloudtv_notifications", MODE_PRIVATE)
                        .edit()
                        .putBoolean("topic_subscribed", false)
                        .putString("topic_subscription_error", error.message.orEmpty())
                        .apply()
                }
        }.onFailure { error ->
            Log.e(TAG, "FCM topic subscription setup failed", error)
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
        private const val TAG = "CloudTVPush"
        private const val TOPIC = "cloudtv_all"
    }
}
