# Cloud TV Play Store release

The Play Store build is a separate `play` build type. The existing direct APK workflow remains the `debug` build and keeps its existing self-update UI. The Play build disables that self-installer and removes `REQUEST_INSTALL_PACKAGES`; Play manages updates for Play-installed copies.

## One-time signing setup

Use one permanent upload keystore for both:
- Direct APK builds (the existing APK workflow already reads these secrets).
- The Play Store AAB (the separate AAB workflow reads the same secrets).

Create the keystore locally and keep a secure offline backup. Never commit it to GitHub or send it in chat:

```bash
keytool -genkeypair -v -keystore cloudtv-signing.keystore -alias cloudtv -keyalg RSA -keysize 2048 -validity 10000
base64 -w 0 cloudtv-signing.keystore
```

On Windows PowerShell, copy the Base64 value with:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("cloudtv-signing.keystore")) | Set-Clipboard
```

Add these four **repository Actions secrets** in GitHub → Settings → Secrets and variables → Actions:

| Secret | Value |
| --- | --- |
| `CLOUDTV_KEYSTORE_BASE64` | The one-line Base64 output |
| `CLOUDTV_KEYSTORE_PASSWORD` | Keystore password |
| `CLOUDTV_KEY_ALIAS` | `cloudtv` |
| `CLOUDTV_KEY_PASSWORD` | Private-key password |

The current APK workflow already uses these exact names. Once present, its next APK will be signed with this persistent key. The APK update manifest deliberately keeps the first transition as a reinstall; subsequent APK updates can be installed in place.

## Build the AAB

After the secrets are set and this change is merged, run **Actions → Build Cloud TV Play Store AAB → Run workflow**. The output is the signed `CloudTV-Play-Store-AAB` artifact. Upload that AAB to the Play Console and enable Play App Signing.

Google Play App Signing uses Google's app-signing key for APKs delivered by Play. The uploaded AAB is signed with the Cloud TV upload key. Direct APK distribution continues to use the Cloud TV upload key; the two distribution channels update through their respective mechanisms.

## Versioning and live catalogue

The direct APK remains `3.2.14` / versionCode `84`; the separate Play bundle is `3.2.15` / versionCode `85`. Increase the Play versionCode for each later Play release. Catalogue, movie, series, episode and channel data continue to refresh from the repository feeds and do not require a new AAB for ordinary content additions.
