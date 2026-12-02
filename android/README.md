# Cloud TV Android

A standalone Android installable app shell for Cloud TV, maintained separately from the existing website.

## Build locally
- Android Studio with Android SDK 36 and JDK 17
- Open this `android/` folder as the project
- Run the `app` configuration, or execute `gradle :app:assembleDebug`

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Build automatically
GitHub Actions builds a debug APK whenever files under `android/` change and also supports manual runs. Download the `cloudtv-android-debug-apk` artifact from the workflow run.

## Behaviour
- Native Android app shell with Cloud TV branding and navigation.
- Loads the current Cloud TV site, so website catalogue/content changes appear without rebuilding the APK.
- Uses Android WebView cache and normal browser storage for the website.
- Does not add an app account, app-owned analytics, or an app-owned viewing-history backend.
- The website and embedded third parties (including ad providers) may process network/device/ad-interaction data. Their processing is not controlled by this app shell.
- Only HTTPS navigation to the Cloud TV domains stays inside the app; other HTTPS destinations open in the external browser.

This APK is intended for direct installation. It is not a Play Store release package. A direct-install APK does not remove copyright or other legal obligations relating to material shown by the website.
