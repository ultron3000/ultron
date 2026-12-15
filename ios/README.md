# Cloud TV for iOS

This is a separate native SwiftUI iOS app. It does not change or share build outputs with the Android app or website.

## Live Cloud TV data

The app reads the repository-generated `cloudtv-app-catalogue.json` and the separate `channels2.json` live-channel feed at runtime. Catalogue updates therefore appear in the iOS app without rebuilding it. The app currently reads:
- Movies and their categories, including Animation
- Series directory entries and their Cloud TV detail pages
- Live channels
- Curated worlds, sequels and studio/franchise collections
- Generated collection and series detail entries

## Automated builds and downloads

Every push affecting `ios/**` or this workflow on the `cloudtv-ios-app` branch runs a hosted macOS build. The workflow:
1. Generates the Xcode project with XcodeGen.
2. Builds the iPhone simulator app.
3. Installs and launches it in an iPhone simulator and saves a screenshot.
4. Builds an unsigned iPhone device IPA.
5. Publishes the IPA and simulator package as assets in a versioned GitHub pre-release, and stores a 90-day Actions artifact.

Open the repository's Releases page and choose the newest **Cloud TV iOS Test Build**. Download `CloudTV-iOS-Unsigned.ipa` for sideloading. The simulator ZIP is not for a physical iPhone.

**Important signing limitation:** the IPA is intentionally unsigned. A user must sign it for their own device using a supported sideloading workflow such as AltStore. The IPA cannot be installed just by tapping a public download link. Apple's free Personal Team provisioning is temporary and must be refreshed periodically; Apple currently documents seven-day expiry and limits for free personal testing. See [Apple's developer account overview](https://developer.apple.com/help/account/basics/about-your-developer-account/).

A Mac or iPhone is not required to run the hosted build. A physical iPhone is still required for real-device installation, playback, layout, rotation, and performance testing.

## Local build on macOS

Install Xcode and XcodeGen, then:

```sh
cd ios
xcodegen generate
xcodebuild -project CloudTV.xcodeproj -scheme CloudTV -destination 'generic/platform=iOS Simulator' build
```

## Playback notes

Direct HLS/MP4 media uses AVPlayer. Provider/embed URLs use WKWebView, with new-window popups and unsupported URL schemes handed to the device browser. Provider support depends on iOS/WebKit compatibility, authentication, region rules and DRM. This is a separate iOS playback implementation; it does not alter Android Media3 or the Android WebView player.
