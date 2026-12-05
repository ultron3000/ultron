# Cloud TV notification system

This service is intentionally independent of Android screens, the media player, catalogue page layouts and navigation. The app subscribes to the stable FCM topic `cloudtv_all`; future catalogue and design changes do not change that contract.

## Included

- Android Firebase Cloud Messaging receiver and notification channel.
- Firebase Analytics SDK for app/notification engagement events.
- Firebase Functions endpoints to send campaigns, list campaign metrics and redirect through tracked links.
- Firestore campaign records with click and unique-browser counts.
- A small authenticated admin console served by Firebase Hosting.
- Firestore rules deny direct client access; campaign operations use the Admin SDK in Cloud Functions.

## One-time Firebase project setup

1. Create a dedicated Firebase project named **Cloud TV** and enable Google Analytics.
2. Register an Android app with package name `store.cloudtv.android`; download `google-services.json` to `android/app/google-services.json`.
3. Register a Web app in the same Firebase project. Copy `admin/firebase-config.example.js` to `admin/firebase-config.js` and fill in the Web app configuration. This file contains public client identifiers, not private credentials.
4. Enable **Cloud Messaging**, **Authentication (Email/Password)**, and **Cloud Firestore**.
5. Create the Firestore database in production mode. Deploy the included `firestore.rules`.
6. Enable Email/Password sign-in and create your administrator account.
7. Enable Email/Password sign-in and create your administrator account.
8. In GitHub repository Settings > Secrets and variables > Actions, add:
   - **Secret** `FIREBASE_SERVICE_ACCOUNT_JSON`: the JSON key for a dedicated deployment service account with the permissions needed to deploy Firebase Functions, Hosting and Firestore rules.
   - **Variable** `FIREBASE_PROJECT_ID`: the exact Firebase project ID.
   - **Variable** `CLOUDTV_ADMIN_EMAILS`: the exact administrator email address (comma-separated if more than one).
9. The included GitHub Actions workflow deploys Hosting, Firestore rules and Functions automatically when notification backend files change. You can also run **Deploy Cloud TV notification backend** manually from Actions.

**Billing note:** Firebase Functions deployment requires the Firebase project to use the Blaze (pay-as-you-go) plan. Do not upgrade or enable billing without reviewing and approving the billing account first. The Functions usage may fit within no-cost allowances, but a billing account is still required.

## Sending a campaign

Open the Firebase Hosting URL after deployment, sign in, provide the announcement and destination, and press **Send notification**. The destination must be HTTPS on one of the approved Cloud TV domains. The backend creates a campaign record and a tracked redirect link automatically.

The dashboard reports send status, tracked link clicks and unique browser visitors. Unique visitors are counted with a random first-party cookie; raw IP addresses are not stored. This is a browser-level estimate, not a verified person-level identity count.

## Future-proofing contract

- FCM topic: `cloudtv_all` (stable; do not rename during app redesigns).
- Data fields: `title`, `body`, `link`, `campaignId`, `contentId`, `imageUrl`.
- Content IDs are opaque identifiers. They must not encode Compose routes, screen positions or HTML layout.
- The tracked redirect stores the final HTTPS destination in Firestore, so a campaign keeps its destination even if app navigation is later redesigned.
- Firebase Dynamic Links are not used; that product shut down on August 25, 2025.

## Still required before live operation

The repository cannot connect to a Firebase project until the Firebase Console project and app registrations exist. Add the Android config file and Web config as described above, deploy the backend, then build and install the Firebase-connected APK. The app's notification permission is requested on Android 13+.
