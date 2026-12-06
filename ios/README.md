# Cloud TV for iOS

This is a separate native SwiftUI iOS app. It does not change or share build outputs with the Android app or website.

## Live Cloud TV data

The app reads the repository-generated `cloudtv-app-catalogue.json` and the separate `channels2.json` live-channel feed at runtime. Catalogue updates therefore appear in the iOS app without rebuilding it. The current catalogue schema is used directly:
- Movies and their categories (including the Animation category)
- Series directory entries and their existing Cloud TV detail pages
- Live channels
- Curated worlds, sequels and studio/franchise collections
- The generated `collectionDetails` entries, so supported collection posters and playback links are presented from their actual data

## Build

The GitHub Actions workflow runs on a macOS runner and produces:
- `CloudTV-iOS-Simulator.zip` — simulator build, not installable on a physical iPhone
- `CloudTV-iOS-Unsigned.ipa` — unsigned device build intended to be signed by a free sideloading tool such as AltStore

A Mac is not required on the user's side for the hosted build. A free Apple Account and an iPhone are needed for free personal sideloading. The user can use AltServer on Windows and AltStore on the iPhone to sign/install the IPA. Free personal provisioning is time-limited (commonly seven days), so the app must be refreshed periodically. This does not mean the app's catalogue or app code disappears after seven days; only the provisioning signature needs renewal.

## Local build on macOS

Install Xcode and XcodeGen, then:

```sh
cd ios
xcodegen generate
xcodebuild -project CloudTV.xcodeproj -scheme CloudTV -destination 'generic/platform=iOS Simulator' build
```

## Playback notes

Direct HLS/MP4 media uses AVPlayer. Provider/embed URLs use WKWebView, with new-window popups and unsupported URL schemes handed to the device browser. Provider support depends on the provider's iOS/WebKit compatibility, authentication, region rules and DRM. This is a separate iOS playback implementation; it does not alter Android Media3 or the Android WebView player.
