# Cloud TV notifications

The notification system uses Firebase Authentication and Firebase Cloud Messaging (FCM) for sign-in and Android delivery. Campaign storage, the authenticated API, and tracked redirect links run through the existing Cloudflare Worker `cloudtv-stats` and its D1 database.

## Architecture

- Android app package: `store.cloudtv.android`.
- Stable FCM topic: `cloudtv_all`.
- Firebase Authentication: Email/Password for the admin dashboard.
- Firebase Cloud Messaging: HTTP v1 API, authenticated with a dedicated service account.
- Cloudflare Worker: `https://cloudtv-stats.jarfri3000.workers.dev`.
- D1 tables: `notification_campaigns` and `notification_visitors`.
- Admin dashboard: `admin/index.html`, using `admin/firebase-config.js`.
- Notification API: `/api/notifications/send` and `/api/notifications/list`.
- Tracked campaign links: `/r/{campaignId}`.

Firebase Functions and Firestore are not used by this implementation. Do not run a Firebase Functions deployment or upgrade Firebase to Blaze for notifications.

## Firebase setup

1. Firebase project ID: `cloud-tv-c7c99`.
2. Android app ID/package: `store.cloudtv.android`; config file is `android/app/google-services.json`.
3. Web app config is stored in `admin/firebase-config.js`. It contains public client identifiers only.
4. Enable Firebase Authentication Email/Password.
5. Register the admin account in Firebase Authentication.
6. Enable the Firebase Cloud Messaging API (HTTP v1), not the deprecated Legacy API.
7. Create a dedicated service account with the Firebase Cloud Messaging API Admin role.

## Cloudflare secret

The Worker requires the service account JSON as the encrypted secret:

- `FCM_SERVICE_ACCOUNT_JSON`

Never commit the service-account JSON file, paste its contents into chat, or place it in the Android project. The service account private key must remain a Cloudflare secret.

The Worker restricts admin operations to the Firebase UID configured by `CLOUDTV_ADMIN_UIDS`; when that variable is absent, it uses the initial admin UID provisioned during setup. Additional administrators should be added by setting the comma-separated `CLOUDTV_ADMIN_UIDS` Worker variable.

## Sending and tracking

The admin dashboard obtains a Firebase ID token after sign-in and sends it to the Worker. The Worker verifies the token signature against Google's Firebase Secure Token public keys, checks the project issuer/audience and the permitted admin UID, then sends an FCM HTTP v1 message to `cloudtv_all`.

FCM accepting a topic message does not prove delivery to every device. Dashboard metrics therefore distinguish FCM acceptance from tracked link clicks and unique browser visitors. Click tracking uses a random first-party cookie and stores a SHA-256 visitor hash, not the raw cookie or IP address.

Destinations are restricted to HTTPS URLs on the approved Cloud TV domains:
- `cloudtv.store`
- `ultron3000.infinityfree.me`
- `cloudtv.free.je`
- `cloudtv.site.je`

## Deployment

Changes under `cloudflare-stats/**` trigger the existing GitHub Actions Cloudflare deployment workflow. It applies D1 migrations and deploys the Worker. The deployment requires the repository secret `CLOUDFLARE_API_TOKEN` with the account permissions used by the existing statistics deployment.

The Firebase Functions deployment workflow has been retired. The old `functions/` source and Firebase Hosting rewrites are legacy files and are not part of the active notification path.

## Free-tier notes

FCM delivery is available without Firebase Functions. Cloudflare Workers and D1 remain subject to their free-tier quotas and limits; exceeding those limits may require waiting for quota reset or reviewing usage. No unlimited delivery or analytics capacity is promised.
