# Cloud TV analytics and operations telemetry

This subsystem is separate from the app catalogue, playback, notifications, and website player code.

## Data flow

- All Android APK buttons on `index.html` and `app.html`, plus the QR code, route through the Cloudflare Worker `/download` endpoint.
- The Worker reads the current `android-update.json` manifest, records a download redirect source, and redirects to the latest GitHub APK.
- GitHub release asset counts provide cumulative APK downloads. Daily D1 records count redirects initiated, not completed downloads.
- Android sends a random installation identifier heartbeat every 60 seconds while the app is foregrounded. The Worker stores only a SHA-256 hash of that identifier.
- Android sends aggregate event types for foreground sessions, catalogue refresh success/failure, playback attempts, and missing/unavailable playback sources.
- The app download page refreshes aggregate statistics every 30 seconds.
- A daily Worker Cron cleans detailed events older than 90 days and generates one AI operations summary from aggregate counts only.

## Collected fields

- Anonymous installation hash, first/last seen timestamps.
- App version and version code; Android SDK level.
- Event type, UTC day, event timestamp, and optional duration.
- Download source label.

No names, email addresses, passwords, search text, media titles, typed input, precise location, or raw installation IDs are written to D1 by this subsystem. Cloudflare may process request metadata as part of its normal platform operation.

## Metric definitions and limits

- Total APK downloads: GitHub's cumulative release-asset download counters for `CloudTV-App-*.apk`; this is not a count of successful installs.
- Downloads today: download redirects initiated through tracked buttons, not proof that the APK completed downloading.
- Total installations: distinct anonymous installation IDs seen by the Worker; reinstalling or clearing app data can create a new ID.
- Active users: installations with a heartbeat in the previous five minutes.
- App sessions: foreground events, not unique people.
- Startup duration: app process launch to first foreground callback.
- Catalogue duration/errors: catalogue refresh attempts and failures.
- Playback attempts: app requests to open a playable source. Missing-source errors are recorded before player startup; this does not yet measure successful stream playback, buffering, or Android OS crashes/ANRs.
- AI insights: one daily Cloudflare Workers AI summary using aggregate metrics only. If AI is unavailable or the free quota is exhausted, operational metrics remain available and the dashboard falls back to deterministic checks.

## Free-tier safeguards

The Worker and D1 use Cloudflare Free-plan allowances. Cloudflare Workers AI uses its included daily free neuron allocation. No paid plan, billing method, external paid AI API, or Firebase Functions deployment is configured by this subsystem. When free quotas are exhausted, requests may fail until reset; the system does not intentionally upgrade or switch to paid usage.

## Automation

- Worker deploys automatically when `cloudflare-stats/**` or its deployment workflow changes on `main`.
- Worker cron runs daily at 00:17 UTC.
- The app dashboard refreshes every 30 seconds.
- Foreground Android heartbeat interval is four minutes; the Worker throttles D1 activity updates to stay within free-tier write allowances.


## Website analytics and live presence

- The shared `assets/js/ga4-domain-tracking.js` script reports to a separate GA4 measurement property for each of the four hostnames.
- It also sends privacy-minimised first-party events to the Cloudflare Worker: page views, content/navigation clicks, search submissions (never the search phrase), player-open attempts, native media events, and scroll milestones.
- A random per-tab session identifier is stored in sessionStorage only. The Worker stores only its SHA-256 hash, domain, page path without query strings, page title, event category, and timestamps.
- Website live visitors are anonymous sessions with a heartbeat in the previous 180 seconds. Heartbeats run once per minute and D1 writes are throttled to no more than once per 45 seconds per session.
- Website insights include active visitors by hostname, page views, unique sessions, top pages, and interaction categories over the previous 24 hours.
- Website event details are retained for up to 90 days; stale live sessions are removed after 24 hours. No names, emails, typed search phrases, query strings, or precise location are collected by this feature.
- `health.html` refreshes website live insights every 30 seconds. The existing app dashboard data remains separate.


## Public status and private operations separation

- `app.html` and `explore.html` display only the public availability of the four independent website properties and selected service dependencies.
- `health-status.json` contains a deliberately limited public status snapshot: check timestamp, public HTTP status, response time, app release/workflow state, and service availability. It does not contain traffic, visitor, installation, crash, event, or diagnostic records.
- The health monitor runs every 15 minutes and after relevant app/backend workflows. The public pages refresh this snapshot every 15 minutes while visible.
- `health.html` continues to retrieve detailed website and app analytics only through Firebase ID tokens validated by the Worker. The Worker allowlists the administrator Firebase UID; CORS is not treated as authentication.
- Public status feed failures do not block catalogue loading, playback, downloads, or app startup.
