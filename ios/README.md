# Cloud TV for iOS

This is a separate native SwiftUI iOS app. It does not change or share build outputs with the Android app.

## Current implementation
- Native SwiftUI discovery UI with For You, Movies, Series, Animation, Live TV and Collections.
- Loads the repository-generated `cloudtv-app-catalogue.json` at runtime, so catalogue updates do not require a new app build.
- Loads live channel data separately from `channels2.json`.
- Uses AVKit for direct media URLs and WKWebView for compatible embedded providers. New-window popups and unsupported URL schemes are handed to the device browser.
- Pull-to-refresh and retry support.

## Build for free
A Mac is required for an actual iOS build. Install Xcode from the Mac App Store and XcodeGen (`brew install xcodegen`), then:

```sh
cd ios
xcodegen generate
xcodebuild -project CloudTV.xcodeproj -scheme CloudTV -destination 'generic/platform=iOS Simulator' build
```

The GitHub Actions workflow builds a simulator app artifact on Apple's hosted macOS runner. A simulator build is not an installable signed iPhone IPA.

## Install on a personal iPhone without paying
Use Xcode on a Mac, sign in with a free Apple ID under Xcode Settings > Accounts, select your iPhone as the run destination, choose your Personal Team under Signing & Capabilities, then Run. Free provisioning is time-limited and needs periodic re-signing. Paid Apple Developer membership is required for TestFlight and normal App Store distribution.

## Playback notes
Provider support depends on the provider's own iOS/WebKit compatibility, authentication, region rules and DRM. Direct HLS/MP4 sources use AVPlayer. The iOS implementation is independent from Android Media3 and Android WebView code; the Android app remains untouched.
