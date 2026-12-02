# Cloud TV Nexus — Native Android

Standalone Jetpack Compose application. The discovery interface is native Android UI; it does not load the Cloud TV website as its home screen.

## Repository-driven catalogue
- `scripts/build-android-catalogue.js` extracts the current movies, series, individual series episode arrays, animation collections and `channels3.json` stream objects.
- `cloudtv-app-catalogue.json` is published by the catalogue workflow after repository updates.
- The app downloads this JSON at launch, so catalogue changes do not require reinstalling the APK.

## App experience
- Native discovery tabs for For You, Movies, Series, Animation and Live TV.
- Poster-led horizontal shelves, studio/network tags, title search and detail views.
- Series episode data is sourced from each matching series detail page.
- Media3 handles supported direct media streams. Embedded provider URLs use an isolated player WebView fallback rather than loading the site layout.
- Favourites/history are not sent to a Cloud TV backend.

## Build
Open this `android/` folder in Android Studio with JDK 17 and Android SDK 36, or run:
`gradle --no-daemon :app:assembleDebug`

GitHub Actions publishes a direct-install debug APK artifact. This is not a Play Store release package.

Stream availability depends on each source and provider; unsupported, expired, region-restricted or DRM-protected feeds may not play on every device. Only use media streams you are authorized to access or distribute.
