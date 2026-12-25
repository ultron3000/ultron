const ALLOWED_ORIGINS = new Set([
  "https://cloudtv.store",
  "https://www.cloudtv.store",
  "https://ultron3000.infinityfree.me",
  "https://cloudtv.free.je",
  "https://cloudtv.site.je"
]);
const GITHUB_RELEASES = "https://api.github.com/repos/ultron3000/ultron/releases?per_page=100";

function headersFor(origin) {
  const headers = {
    "Cache-Control": "no-store",
    "Content-Type": "application/json; charset=utf-8",
    "Vary": "Origin"
  };
  if (ALLOWED_ORIGINS.has(origin)) {
    headers["Access-Control-Allow-Origin"] = origin;
    headers["Access-Control-Allow-Methods"] = "GET, POST, OPTIONS";
    headers["Access-Control-Allow-Headers"] = "Authorization, Content-Type";
    headers["Access-Control-Max-Age"] = "86400";
  }
  return headers;
}

function json(data, status, headers) {
  return new Response(JSON.stringify(data), { status, headers });
}
async function readDashboardCache(env, key, freshSeconds = 30, allowStale = false) {
  try {
    if (!env.DASHBOARD_CACHE) return null;
    const record = await env.DASHBOARD_CACHE.get("dashboard:" + key, "json");
    if (!record) return null;
    const ageSeconds = Math.max(0, (Date.now() - Number(record.storedAt || 0)) / 1000);
    if (!record.data || (!allowStale && ageSeconds > freshSeconds) || ageSeconds > 604800) return null;
    return { data: record.data, ageSeconds };
  } catch { return null; }
}
async function writeDashboardCache(env, key, data) {
  try {
    if (!env.DASHBOARD_CACHE) return;
    await env.DASHBOARD_CACHE.put("dashboard:" + key, JSON.stringify({ data, storedAt: Date.now() }), { expirationTtl: 604800 });
  } catch (error) { console.warn("Dashboard snapshot cache write failed", String(error?.message || error)); }
}

async function hashInstallId(value) {
  const bytes = new TextEncoder().encode(value);
  const digest = await crypto.subtle.digest("SHA-256", bytes);
  return [...new Uint8Array(digest)].map(v => v.toString(16).padStart(2, "0")).join("");
}

async function githubApkDownloads() {
  const cacheKey = new Request("https://cloudtv-stats-cache.internal/github-apk-downloads");
  const cache = caches.default;
  const cached = await cache.match(cacheKey);
  if (cached) {
    try { return await cached.json(); } catch {}
  }

  let total = 0;
  let releasesSeen = 0;
  for (let page = 1; page <= 5; page++) {
    const response = await fetch(GITHUB_RELEASES + "&page=" + page, {
      headers: {
        "Accept": "application/vnd.github+json",
        "X-GitHub-Api-Version": "2022-11-28",
        "User-Agent": "CloudTV-Statistics"
      }
    });
    if (!response.ok) throw new Error("GitHub release data unavailable (" + response.status + ")");
    const releases = await response.json();
    if (!Array.isArray(releases)) throw new Error("Unexpected GitHub release response");
    releasesSeen += releases.length;
    for (const release of releases) {
      for (const asset of (release.assets || [])) {
        if (/^CloudTV-App-[\w.-]+\.apk$/i.test(String(asset.name || ""))) total += Number(asset.download_count || 0);
      }
    }
    if (releases.length < 100) break;
  }

  const result = { totalDownloads: total, releasesChecked: releasesSeen };
  await cache.put(cacheKey, new Response(JSON.stringify(result), {
    headers: { "Cache-Control": "public, max-age=60", "Content-Type": "application/json" }
  }));
  return result;
}


let cachedFcmToken = null;
let cachedFcmTokenExpiry = 0;

function b64url(input) {
  const bytes = typeof input === "string" ? new TextEncoder().encode(input) : new Uint8Array(input);
  let binary = "";
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary).replace(/=/g, "").replace(/\+/g, "-").replace(/\//g, "_");
}
function decodeB64url(value) {
  const normalized = value.replace(/-/g, "+").replace(/_/g, "/");
  const binary = atob(normalized + "=".repeat((4 - normalized.length % 4) % 4));
  return Uint8Array.from(binary, c => c.charCodeAt(0));
}
async function sha256Hex(value) {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value));
  return [...new Uint8Array(digest)].map(v => v.toString(16).padStart(2, "0")).join("");
}
async function verifyFirebaseAdmin(request, env) {
  const match = (request.headers.get("Authorization") || "").match(/^Bearer\s+(.+)$/i);
  if (!match) throw new Error("Authentication required");
  const parts = match[1].split(".");
  if (parts.length !== 3) throw new Error("Invalid authentication token");
  const header = JSON.parse(new TextDecoder().decode(decodeB64url(parts[0])));
  const claims = JSON.parse(new TextDecoder().decode(decodeB64url(parts[1])));
  const now = Math.floor(Date.now() / 1000);
  if (header.alg !== "RS256" || !header.kid || claims.aud !== "cloud-tv-c7c99" ||
      claims.iss !== "https://securetoken.google.com/cloud-tv-c7c99" ||
      !claims.sub || claims.exp <= now || claims.iat > now + 60) {
    throw new Error("Invalid or expired Firebase login");
  }
  const allowedUids = String(env.CLOUDTV_ADMIN_UIDS || "Lr3lMIdPwWbpSpiJ228AFSkC10X2").split(",").map(v => v.trim()).filter(Boolean);
  if (!allowedUids.includes(String(claims.sub))) {
    throw new Error("This Firebase account is not authorised to manage Cloud TV notifications");
  }
  const jwksResponse = await fetch("https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com", { cf: { cacheTtl: 3600, cacheEverything: true } });
  if (!jwksResponse.ok) throw new Error("Unable to verify Firebase login");
  const jwks = await jwksResponse.json();
  const jwk = (jwks.keys || []).find(key => key.kid === header.kid);
  if (!jwk) throw new Error("Firebase signing key not found");
  const publicKey = await crypto.subtle.importKey("jwk", jwk, { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["verify"]);
  const valid = await crypto.subtle.verify("RSASSA-PKCS1-v1_5", publicKey, decodeB64url(parts[2]), new TextEncoder().encode(parts[0] + "." + parts[1]));
  if (!valid) throw new Error("Firebase login signature is invalid");
  return claims;
}
async function getFcmAccessToken(env) {
  if (cachedFcmToken && cachedFcmTokenExpiry > Date.now() + 60000) return cachedFcmToken;
  if (!env.FCM_SERVICE_ACCOUNT_JSON) throw new Error("FCM sender credentials are not configured");
  const account = JSON.parse(env.FCM_SERVICE_ACCOUNT_JSON);
  const now = Math.floor(Date.now() / 1000);
  const header = b64url(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const payload = b64url(JSON.stringify({
    iss: account.client_email,
    aud: "https://oauth2.googleapis.com/token",
    scope: "https://www.googleapis.com/auth/firebase.messaging",
    iat: now,
    exp: now + 3600
  }));
  const unsigned = header + "." + payload;
  const pem = account.private_key.replace(/-----BEGIN PRIVATE KEY-----|-----END PRIVATE KEY-----|\s/g, "");
  const keyBytes = Uint8Array.from(atob(pem), c => c.charCodeAt(0));
  const key = await crypto.subtle.importKey("pkcs8", keyBytes, { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["sign"]);
  const signature = await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, new TextEncoder().encode(unsigned));
  const assertion = unsigned + "." + b64url(signature);
  const tokenResponse = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({ grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer", assertion })
  });
  const tokenData = await tokenResponse.json();
  if (!tokenResponse.ok || !tokenData.access_token) throw new Error("Google OAuth token request failed: " + (tokenData.error_description || tokenData.error || tokenResponse.status));
  cachedFcmToken = tokenData.access_token;
  cachedFcmTokenExpiry = Date.now() + Number(tokenData.expires_in || 3600) * 1000;
  return cachedFcmToken;
}
async function sendFcmTopic(env, data) {
  const account = JSON.parse(env.FCM_SERVICE_ACCOUNT_JSON);
  const token = await getFcmAccessToken(env);
  const response = await fetch("https://fcm.googleapis.com/v1/projects/" + encodeURIComponent(account.project_id) + "/messages:send", {
    method: "POST",
    headers: { "Authorization": "Bearer " + token, "Content-Type": "application/json" },
    body: JSON.stringify({ message: { topic: "cloudtv_all", data, android: { priority: "HIGH" } } })
  });
  const result = await response.json();
  if (!response.ok) throw new Error("FCM send failed: " + (result.error?.message || response.status));
  return result.name || "accepted";
}
function safeCampaignDestination(value) {
  let target;
  try { target = new URL(value); } catch { throw new Error("Enter a valid HTTPS destination URL"); }
  const hosts = new Set(["cloudtv.store", "www.cloudtv.store", "ultron3000.infinityfree.me", "cloudtv.free.je", "cloudtv.site.je"]);
  if (target.protocol !== "https:" || !hosts.has(target.hostname.toLowerCase())) throw new Error("Destination must use an approved Cloud TV domain");
  return target.toString();
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const origin = request.headers.get("Origin") || "";
    const headers = headersFor(origin);

    if (request.method === "OPTIONS") {
      if (origin && !ALLOWED_ORIGINS.has(origin)) return new Response(null, { status: 403 });
      return new Response(null, { status: 204, headers });
    }

    if (origin && !ALLOWED_ORIGINS.has(origin)) {
      return json({ error: "Origin not allowed" }, 403, headers);
    }


    if (url.pathname === "/api/admin/session" && request.method === "GET") {
      try {
        await verifyFirebaseAdmin(request, env);
        return json({ ok: true, role: "administrator" }, 200, headers);
      } catch (error) {
        return json({ ok: false, error: "Administrator access required" }, 403, headers);
      }
    }

    if (url.pathname === "/api/notifications/send" && request.method === "POST") {
      try {
        const admin = await verifyFirebaseAdmin(request, env);
        let body;
        try { body = await request.json(); } catch { return json({ error: "Invalid JSON" }, 400, headers); }
        const title = String(body?.title || "Cloud TV Update").trim().slice(0, 80);
        const messageBody = String(body?.body || "").trim().slice(0, 240);
        if (!messageBody) return json({ error: "Add the announcement text first" }, 400, headers);
        const destinationInput = String(body?.destination || "").trim();
        // Destination URLs are optional: Android notifications open Cloud TV directly.
        const destination = destinationInput ? safeCampaignDestination(destinationInput) : "";
        const imageUrl = String(body?.imageUrl || "").trim().slice(0, 1500);
        if (imageUrl && !/^https:\/\//i.test(imageUrl)) return json({ error: "Image must be an HTTPS URL" }, 400, headers);
        const contentId = String(body?.contentId || "").slice(0, 160);
        const campaignId = crypto.randomUUID().replace(/-/g, "");
        const trackingUrl = destination ? "https://cloudtv-stats.jarfri3000.workers.dev/r/" + campaignId : "";
        const now = Math.floor(Date.now() / 1000);
        await env.DB.prepare("INSERT INTO notification_campaigns (campaign_id,title,body,destination,tracking_url,image_url,content_id,status,topic,created_at,created_by) VALUES (?,?,?,?,?,?,?,?,?,?,?)")
          .bind(campaignId,title,messageBody,destination,trackingUrl,imageUrl || null,contentId || null,"sending","cloudtv_all",now,String(admin.email).slice(0,254)).run();
        try {
          const messageData = { title, body: messageBody, campaignId, contentId, imageUrl };
          // Only attach a web tracking link when the admin explicitly supplied a destination.
          if (trackingUrl) messageData.link = trackingUrl;
          const messageId = await sendFcmTopic(env, messageData);
          await env.DB.prepare("UPDATE notification_campaigns SET status='sent',message_id=?,sent_at=? WHERE campaign_id=?")
            .bind(messageId,Math.floor(Date.now()/1000),campaignId).run();
          return json({ ok:true,campaignId,trackingUrl,status:"sent",fcmAccepted:true },200,headers);
        } catch (error) {
          await env.DB.prepare("UPDATE notification_campaigns SET status='failed',error=? WHERE campaign_id=?")
            .bind(String(error?.message || error).slice(0,500),campaignId).run();
          throw error;
        }
      } catch (error) {
        const status = /Authentication|authorised|Firebase login/i.test(String(error?.message)) ? 403 : 400;
        return json({ error: String(error?.message || "Unable to send notification") },status,headers);
      }
    }

    if (url.pathname === "/api/notifications/list" && request.method === "GET") {
      try {
        await verifyFirebaseAdmin(request, env);
        const rows = await env.DB.prepare("SELECT campaign_id AS id,title,body,status,topic,created_at AS createdAt,sent_at AS sentAt,message_id AS messageId,click_count AS clickCount,unique_click_count AS uniqueClickCount,CASE WHEN status='sent' THEN 1 ELSE 0 END AS fcmAccepted,tracking_url AS trackingUrl FROM notification_campaigns ORDER BY created_at DESC LIMIT 50").all();
        return json({ campaigns: rows.results || [] },200,headers);
      } catch (error) {
        return json({ error: String(error?.message || "Not authorised") },403,headers);
      }
    }

    if (url.pathname.startsWith("/r/") && request.method === "GET") {
      const campaignId = url.pathname.slice(3).split("/")[0];
      if (!/^[a-f0-9]{32}$/.test(campaignId)) return new Response("Campaign link not found",{status:404});
      const campaign = await env.DB.prepare("SELECT destination FROM notification_campaigns WHERE campaign_id=? AND status='sent'").bind(campaignId).first();
      if (!campaign?.destination) return new Response("Campaign link not found",{status:404});
      const cookie = (request.headers.get("Cookie") || "").match(/(?:^|; )ctv_visitor=([A-Za-z0-9_-]{16,80})/);
      const visitorId = cookie?.[1] || b64url(crypto.getRandomValues(new Uint8Array(24)));
      const visitorHash = await sha256Hex(visitorId);
      const now = Math.floor(Date.now()/1000);
      const inserted = await env.DB.prepare("INSERT OR IGNORE INTO notification_visitors (campaign_id,visitor_hash,first_seen_at) VALUES (?,?,?)").bind(campaignId,visitorHash,now).run();
      await env.DB.prepare("UPDATE notification_campaigns SET click_count=click_count+1, unique_click_count=unique_click_count+? WHERE campaign_id=?")
        .bind(Number(inserted.meta?.changes || 0) > 0 ? 1 : 0,campaignId).run();
      const responseHeaders = new Headers({ "Location": campaign.destination, "Cache-Control":"no-store", "Referrer-Policy":"no-referrer" });
      if (!cookie) responseHeaders.append("Set-Cookie","ctv_visitor="+visitorId+"; Max-Age=31536000; Path=/; Secure; SameSite=Lax");
      return new Response(null,{status:302,headers:responseHeaders});
    }

    if (url.pathname === "/health" && request.method === "GET") {
      try {
        await env.DB.prepare("SELECT 1 AS ok").first();
        return json({ ok: true, database: "connected", service: "cloudtv-stats", updatedAt: new Date().toISOString() }, 200, headers);
      } catch {
        return json({ ok: false, database: "unavailable", service: "cloudtv-stats" }, 503, headers);
      }
    }

    if (url.pathname === "/download" && request.method === "GET") {
      const source = String(url.searchParams.get("source") || "unknown").slice(0, 40).replace(/[^a-zA-Z0-9_-]/g, "");
      const manifestUrl = "https://raw.githubusercontent.com/ultron3000/ultron/main/android-update.json";
      let apkUrl = "https://github.com/ultron3000/ultron/releases/download/cloudtv-android-latest/CloudTV-App-3.2.10.apk";
      try {
        const manifestResponse = await fetch(manifestUrl, {
          headers: { "Accept": "application/json", "Cache-Control": "no-cache" }
        });
        if (manifestResponse.ok) {
          const manifest = await manifestResponse.json();
          const candidate = new URL(String(manifest.apkUrl || ""));
          if (candidate.protocol === "https:" && candidate.hostname === "github.com" &&
              candidate.pathname.startsWith("/ultron3000/ultron/releases/download/") &&
              candidate.pathname.toLowerCase().endsWith(".apk")) {
            apkUrl = candidate.toString();
          }
        }
      } catch {}
      const now = Math.floor(Date.now() / 1000);
      const utcDay = new Date(now * 1000).toISOString().slice(0, 10);
      try {
        await env.DB.prepare(
          "INSERT INTO download_events (created_at, utc_day, event_type, source) VALUES (?, ?, 'apk_download_redirect', ?)"
        ).bind(now, utcDay, source || "unknown").run();
      } catch {
        // Never block the APK download if analytics storage is temporarily unavailable.
      }
      return new Response(null, {
        status: 302,
        headers: {
          "Location": apkUrl,
          "Cache-Control": "no-store",
          "Referrer-Policy": "no-referrer"
        }
      });
    }

    if (url.pathname === "/api/heartbeat" && request.method === "POST") {
      let body;
      try { body = await request.json(); } catch { return json({ error: "Invalid JSON" }, 400, headers); }
      const installId = String(body?.installId || "");
      if (!/^[A-Za-z0-9_-]{20,80}$/.test(installId)) {
        return json({ error: "A valid anonymous installation ID is required" }, 400, headers);
      }
      const appVersion = String(body?.appVersion || "").slice(0, 24);
      const appVersionCode = Number.isInteger(Number(body?.appVersionCode)) ? Math.max(0, Math.min(2147483647, Number(body.appVersionCode))) : null;
      const androidSdk = Number.isInteger(Number(body?.androidSdk)) ? Math.max(0, Math.min(100, Number(body.androidSdk))) : null;
      const distribution = ["apk","play"].includes(String(body?.distribution || "").toLowerCase()) ? String(body.distribution).toLowerCase() : "unknown";
      const installHash = await hashInstallId(installId);
      const now = Math.floor(Date.now() / 1000);
      await env.DB.prepare(
        "INSERT INTO active_installs (install_hash, first_seen_at, last_seen_at) VALUES (?, ?, ?) " +
        "ON CONFLICT(install_hash) DO UPDATE SET last_seen_at = excluded.last_seen_at"
      ).bind(installHash, now, now).run();
      await env.DB.prepare(
        "INSERT INTO install_registry (install_hash, first_seen_at, last_seen_at, app_version, app_version_code, android_sdk, distribution) " +
        "VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT(install_hash) DO UPDATE SET " +
        "last_seen_at = excluded.last_seen_at, app_version = excluded.app_version, " +
        "app_version_code = excluded.app_version_code, android_sdk = excluded.android_sdk, distribution = excluded.distribution " +
        "WHERE install_registry.last_seen_at < excluded.last_seen_at - 180 " +
        "OR install_registry.app_version IS NOT excluded.app_version " +
        "OR install_registry.app_version_code IS NOT excluded.app_version_code " +
        "OR install_registry.android_sdk IS NOT excluded.android_sdk " +
        "OR install_registry.distribution IS NOT excluded.distribution"
      ).bind(installHash, now, now, appVersion || null, appVersionCode, androidSdk, distribution).run();
      // A heartbeat is a real device-presence signal, not a user interaction.
      // Persist its coarse Cloudflare location in the existing app event schema.
      const utcDay = new Date(now * 1000).toISOString().slice(0, 10);
      await env.DB.prepare(
        "INSERT INTO app_events (install_hash, created_at, utc_day, event_type, app_version, app_version_code, duration_ms, distribution, country_code, region_name, city_name, latitude, longitude, edge_colo) VALUES (?, ?, ?, 'app_heartbeat', ?, ?, NULL, ?, ?, ?, ?, ?, ?, ?)"
      ).bind(installHash, now, utcDay, appVersion || null, appVersionCode, distribution,
        String(request.cf?.country || "").slice(0,2) || null,
        String(request.cf?.region || "").replace(/[<>]/g,"").slice(0,80) || null,
        String(request.cf?.city || "").replace(/[<>]/g,"").slice(0,80) || null,
        Number.isFinite(Number(request.cf?.latitude)) && Number.isFinite(Number(request.cf?.longitude)) ? Math.round(Number(request.cf.latitude)*10)/10 : null,
        Number.isFinite(Number(request.cf?.latitude)) && Number.isFinite(Number(request.cf?.longitude)) ? Math.round(Number(request.cf.longitude)*10)/10 : null,
        String(request.cf?.colo || "").replace(/[^A-Z0-9]/g,"").slice(0,8) || null).run();
      return json({ ok: true, receivedAt: new Date(now * 1000).toISOString(), distribution }, 200, headers);
    }

    if (url.pathname === "/api/event" && request.method === "POST") {
      let body;
      try { body = await request.json(); } catch { return json({ error: "Invalid JSON" }, 400, headers); }
      const installId = String(body?.installId || "");
      const allowedEvents = new Set(["app_foreground", "catalogue_refresh", "catalogue_error", "playback_start", "playback_error"]);
      const eventType = String(body?.eventType || "");
      const distribution = ["apk","play"].includes(String(body?.distribution || "").toLowerCase()) ? String(body.distribution).toLowerCase() : "unknown";
      if (!/^[A-Za-z0-9_-]{20,80}$/.test(installId) || !allowedEvents.has(eventType)) {
        return json({ error: "Invalid analytics event" }, 400, headers);
      }
      const appVersion = String(body?.appVersion || "").slice(0, 24);
      const appVersionCode = Number.isInteger(Number(body?.appVersionCode)) ? Math.max(0, Math.min(2147483647, Number(body.appVersionCode))) : null;
      const durationMs = Number.isFinite(Number(body?.durationMs)) ? Math.max(0, Math.min(600000, Math.round(Number(body.durationMs)))) : null;
      const installHash = await hashInstallId(installId);
      const now = Math.floor(Date.now() / 1000);
      const utcDay = new Date(now * 1000).toISOString().slice(0, 10);
      // A valid foreground / catalogue / playback event also proves the app is
      // active. Keep the live counter resilient if a periodic heartbeat is missed.
      await env.DB.prepare(
        "INSERT INTO active_installs (install_hash, first_seen_at, last_seen_at) VALUES (?, ?, ?) ON CONFLICT(install_hash) DO UPDATE SET last_seen_at = excluded.last_seen_at"
      ).bind(installHash, now, now).run();
      await env.DB.prepare(
        "INSERT INTO install_registry (install_hash, first_seen_at, last_seen_at, app_version, app_version_code, android_sdk, distribution) VALUES (?, ?, ?, ?, ?, NULL, ?) " +
        "ON CONFLICT(install_hash) DO UPDATE SET last_seen_at=excluded.last_seen_at, app_version=COALESCE(excluded.app_version,install_registry.app_version), app_version_code=COALESCE(excluded.app_version_code,install_registry.app_version_code), distribution=CASE WHEN excluded.distribution='unknown' THEN install_registry.distribution ELSE excluded.distribution END"
      ).bind(installHash, now, now, appVersion || null, appVersionCode, distribution).run();
      await env.DB.prepare(
        "INSERT INTO app_events (install_hash, created_at, utc_day, event_type, app_version, app_version_code, duration_ms, distribution, country_code, region_name, city_name, latitude, longitude, edge_colo) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
      ).bind(installHash, now, utcDay, eventType, appVersion || null, appVersionCode, durationMs, distribution, String(request.cf?.country || "").slice(0,2) || null, String(request.cf?.region || "").replace(/[<>]/g,"").slice(0,80) || null, String(request.cf?.city || "").replace(/[<>]/g,"").slice(0,80) || null, Number.isFinite(Number(request.cf?.latitude)) && Number.isFinite(Number(request.cf?.longitude)) ? Math.round(Number(request.cf.latitude)*10)/10 : null, Number.isFinite(Number(request.cf?.latitude)) && Number.isFinite(Number(request.cf?.longitude)) ? Math.round(Number(request.cf.longitude)*10)/10 : null, String(request.cf?.colo || "").replace(/[^A-Z0-9]/g,"").slice(0,8) || null).run();
      return json({ ok: true }, 202, headers);
    }

    if (url.pathname === "/api/download" && request.method === "POST") {
      const now = Math.floor(Date.now() / 1000);
      const utcDay = new Date(now * 1000).toISOString().slice(0, 10);
      await env.DB.prepare(
        "INSERT INTO download_events (created_at, utc_day, event_type, source) VALUES (?, ?, 'apk_click', 'legacy')"
      ).bind(now, utcDay).run();
      return json({ ok: true }, 202, headers);
    }

    if (url.pathname === "/api/web/heartbeat" && request.method === "POST") {
      let body;
      try { body = await request.json(); } catch { return json({ error: "Invalid JSON" }, 400, headers); }
      const sessionId = String(body?.sessionId || "");
      const domain = String(body?.domain || "").toLowerCase();
      const pagePath = String(body?.pagePath || "/").split("?")[0].split("#")[0].slice(0, 180);
      const pageTitle = String(body?.pageTitle || "").replace(/[<>]/g, "").slice(0, 120);
      const sourceType = ["direct","search","social","referral","internal","unknown"].includes(String(body?.sourceType || "")) ? String(body.sourceType) : "unknown";
      const referrerHost = String(body?.referrerHost || "").toLowerCase().replace(/[^a-z0-9.-]/g, "").slice(0, 120) || null;
      const allowedDomains = new Set(["cloudtv.store", "cloudtv.site.je", "cloudtv.free.je", "ultron3000.infinityfree.me"]);
      if (!/^[A-Za-z0-9_-]{24,80}$/.test(sessionId) || !allowedDomains.has(domain) || !pagePath.startsWith("/")) {
        return json({ error: "Invalid website session" }, 400, headers);
      }
      const sessionHash = await sha256Hex(sessionId);
      const now = Math.floor(Date.now() / 1000);
      await env.DB.prepare(
        "INSERT INTO web_sessions (session_hash, domain, page_path, page_title, first_seen_at, last_seen_at, source_type, referrer_host, country_code, region_name, city_name, latitude, longitude, edge_colo) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) " +
        "ON CONFLICT(session_hash) DO UPDATE SET domain=excluded.domain, page_path=excluded.page_path, page_title=excluded.page_title, last_seen_at=excluded.last_seen_at, source_type=excluded.source_type, referrer_host=excluded.referrer_host, country_code=excluded.country_code, region_name=excluded.region_name, city_name=excluded.city_name, latitude=excluded.latitude, longitude=excluded.longitude, edge_colo=excluded.edge_colo " +
        "WHERE web_sessions.last_seen_at < excluded.last_seen_at - 45"
      ).bind(sessionHash, domain, pagePath, pageTitle || null, now, now, sourceType, referrerHost, String(request.cf?.country || "").slice(0,2) || null, String(request.cf?.region || "").replace(/[<>]/g,"").slice(0,80) || null, String(request.cf?.city || "").replace(/[<>]/g,"").slice(0,80) || null, Number.isFinite(Number(request.cf?.latitude)) && Number.isFinite(Number(request.cf?.longitude)) ? Math.round(Number(request.cf.latitude)*10)/10 : null, Number.isFinite(Number(request.cf?.latitude)) && Number.isFinite(Number(request.cf?.longitude)) ? Math.round(Number(request.cf.longitude)*10)/10 : null, String(request.cf?.colo || "").replace(/[^A-Z0-9]/g,"").slice(0,8) || null).run();
      return json({ ok: true }, 200, headers);
    }

    if (url.pathname === "/api/web/event" && request.method === "POST") {
      let body;
      try { body = await request.json(); } catch { return json({ error: "Invalid JSON" }, 400, headers); }
      const sessionId = String(body?.sessionId || "");
      const domain = String(body?.domain || "").toLowerCase();
      const pagePath = String(body?.pagePath || "/").split("?")[0].split("#")[0].slice(0, 180);
      const eventType = String(body?.eventType || "");
      const allowedDomains = new Set(["cloudtv.store", "cloudtv.site.je", "cloudtv.free.je", "ultron3000.infinityfree.me"]);
      const allowedEvents = new Set(["page_view", "content_click", "navigation_click", "site_search", "player_open", "outbound_click", "media_start", "media_error", "media_progress", "scroll_depth"]);
      const eventLabel = String(body?.eventLabel || "").replace(/[<>]/g, "").trim().slice(0, 100);
      const sourceType = ["direct","search","social","referral","internal","unknown"].includes(String(body?.sourceType || "")) ? String(body.sourceType) : "unknown";
      const referrerHost = String(body?.referrerHost || "").toLowerCase().replace(/[^a-z0-9.-]/g, "").slice(0, 120) || null;
      if (!/^[A-Za-z0-9_-]{24,80}$/.test(sessionId) || !allowedDomains.has(domain) || !pagePath.startsWith("/") || !allowedEvents.has(eventType)) {
        return json({ error: "Invalid website analytics event" }, 400, headers);
      }
      const sessionHash = await sha256Hex(sessionId);
      const now = Math.floor(Date.now() / 1000);
      const utcDay = new Date(now * 1000).toISOString().slice(0, 10);
      await env.DB.prepare(
        "INSERT INTO web_events (session_hash, domain, page_path, event_type, event_label, created_at, utc_day, source_type, referrer_host) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)"
      ).bind(sessionHash, domain, pagePath, eventType, eventLabel || null, now, utcDay, sourceType, referrerHost).run();
      return json({ ok: true }, 202, headers);
    }


    if (url.pathname === "/api/geo/stats" && request.method === "GET") {
      try { await verifyFirebaseAdmin(request, env); }
      catch (error) { return json({ error: "Administrator access required" }, 403, headers); }
      const cachedPayload = await readDashboardCache(env, "geo", 60);
      if (cachedPayload) return json(cachedPayload.data, 200, headers);
      const now = Math.floor(Date.now() / 1000), since = now - 180, eventSince = now - 300, previousEventSince = now - 600;
      try {
        const [active, appActive, webLocations, appLocations, connections, webEvents, appEvents, edgeWeb, edgeApp, eventTotal, previousEventTotal, errorTotal, appVariantActive, countryCoverage] = await Promise.all([
          env.DB.prepare("SELECT COUNT(*) AS count FROM web_sessions WHERE last_seen_at >= ?").bind(since).first(),
          env.DB.prepare("SELECT COUNT(DISTINCT install_hash) AS count FROM active_installs WHERE last_seen_at >= ?").bind(now - 300).first(),
          env.DB.prepare("SELECT country_code AS country, region_name AS region, city_name AS city, latitude AS lat, longitude AS lon, COUNT(*) AS sessions FROM web_sessions WHERE last_seen_at >= ? GROUP BY country_code, region_name, city_name, latitude, longitude ORDER BY sessions DESC LIMIT 80").bind(since).all(),
          env.DB.prepare("SELECT country_code AS country, region_name AS region, city_name AS city, latitude AS lat, longitude AS lon, COALESCE(distribution,'unknown') AS distribution, COUNT(DISTINCT install_hash) AS signals FROM app_events WHERE created_at >= ? GROUP BY country_code, region_name, city_name, latitude, longitude, COALESCE(distribution,'unknown') ORDER BY signals DESC LIMIT 120").bind(eventSince).all(),
          env.DB.prepare("SELECT domain, page_path AS page, country_code AS country, region_name AS region, city_name AS city, COUNT(*) AS sessions FROM web_sessions WHERE last_seen_at >= ? GROUP BY domain, page_path, country_code, region_name, city_name ORDER BY sessions DESC LIMIT 18").bind(since).all(),
          env.DB.prepare("SELECT e.event_type AS type, e.created_at AS at, e.domain, e.page_path AS page, s.country_code AS country, s.region_name AS region, s.city_name AS city, s.latitude AS lat, s.longitude AS lon, 'website' AS source FROM web_events e LEFT JOIN web_sessions s ON s.session_hash=e.session_hash WHERE e.created_at >= ? ORDER BY e.created_at DESC LIMIT 24").bind(eventSince).all(),
          env.DB.prepare("SELECT event_type AS type, created_at AS at, distribution, app_version, country_code AS country, region_name AS region, city_name AS city, latitude AS lat, longitude AS lon, 'app' AS source FROM app_events WHERE created_at >= ? ORDER BY CASE WHEN event_type='app_heartbeat' THEN 1 ELSE 0 END, created_at DESC LIMIT 24").bind(eventSince).all(),
          env.DB.prepare("SELECT edge_colo AS colo, country_code AS country, COUNT(*) AS signals FROM web_sessions WHERE last_seen_at >= ? AND edge_colo IS NOT NULL GROUP BY edge_colo, country_code ORDER BY signals DESC LIMIT 12").bind(since).all(),
          env.DB.prepare("SELECT edge_colo AS colo, country_code AS country, COUNT(*) AS signals FROM app_events WHERE created_at >= ? AND edge_colo IS NOT NULL GROUP BY edge_colo, country_code ORDER BY signals DESC LIMIT 12").bind(since).all(),
          env.DB.prepare("SELECT COUNT(*) AS count FROM (SELECT created_at FROM web_events WHERE created_at >= ? UNION ALL SELECT created_at FROM app_events WHERE created_at >= ? AND event_type <> 'app_heartbeat')").bind(eventSince,eventSince).first(),
          env.DB.prepare("SELECT COUNT(*) AS count FROM (SELECT created_at FROM web_events WHERE created_at >= ? AND created_at < ? UNION ALL SELECT created_at FROM app_events WHERE created_at >= ? AND created_at < ? AND event_type <> 'app_heartbeat')").bind(previousEventSince,eventSince,previousEventSince,eventSince).first(),
          env.DB.prepare("SELECT COUNT(*) AS count FROM (SELECT created_at FROM web_events WHERE created_at >= ? AND event_type='media_error' UNION ALL SELECT created_at FROM app_events WHERE created_at >= ? AND event_type IN ('playback_error','catalogue_error'))").bind(eventSince,eventSince).first(),
          env.DB.prepare("SELECT COALESCE(ir.distribution,'unknown') AS distribution, COUNT(DISTINCT ai.install_hash) AS count FROM active_installs ai LEFT JOIN install_registry ir ON ir.install_hash=ai.install_hash WHERE ai.last_seen_at >= ? GROUP BY COALESCE(ir.distribution,'unknown')").bind(now - 300).all(),
          env.DB.prepare("SELECT country_code AS country FROM web_sessions WHERE last_seen_at >= ? AND country_code IS NOT NULL UNION SELECT country_code AS country FROM app_events WHERE created_at >= ? AND country_code IS NOT NULL").bind(since,eventSince).all()
        ]);
        const merged = new Map();
        for (const row of webLocations?.results || []) {
          const key = [row.country || "XX",row.region || "",row.city || "City not reported"].join("|");
          const item = merged.get(key) || { country:row.country,region:row.region,city:row.city,lat:null,lon:null,webSessions:0,appSignals:0 };
          const lat = row.lat == null ? null : Number(row.lat), lon = row.lon == null ? null : Number(row.lon);
          if (item.lat == null && Number.isFinite(lat) && Number.isFinite(lon)) { item.lat=lat; item.lon=lon; }
          item.webSessions += Number(row.sessions || 0); merged.set(key,item);
        }
        for (const row of appLocations?.results || []) {
          const key = [row.country || "XX",row.region || "",row.city || "City not reported"].join("|");
          const item = merged.get(key) || { country:row.country,region:row.region,city:row.city,lat:null,lon:null,webSessions:0,appSignals:0,apkSignals:0,playSignals:0,unknownSignals:0 };
          const lat = row.lat == null ? null : Number(row.lat), lon = row.lon == null ? null : Number(row.lon);
          if (item.lat == null && Number.isFinite(lat) && Number.isFinite(lon)) { item.lat=lat; item.lon=lon; }
          const variant = ["apk","play"].includes(String(row.distribution||"").toLowerCase()) ? String(row.distribution).toLowerCase() : "unknown";
          item.appSignals += Number(row.signals || 0);
          item[variant+"Signals"] = Number(item[variant+"Signals"]||0) + Number(row.signals||0);
          merged.set(key,item);
        }
        const edgeMap = new Map();
        for (const row of [...(edgeWeb?.results || []),...(edgeApp?.results || [])]) {
          const key = [row.colo,row.country].join("|");
          const item = edgeMap.get(key) || { colo:row.colo,country:row.country,signals:0 };
          item.signals += Number(row.signals || 0); edgeMap.set(key,item);
        }
        const events = [...(webEvents?.results || []),...(appEvents?.results || [])].map(x => ({...x,at:Number(x.at)})).sort((a,b)=>b.at-a.at).slice(0,30);
        const payload = {
          activeSessions:Number(active?.count || 0), activeAppSources:Number(appActive?.count || 0),
          activeAppVariants:Object.fromEntries((appVariantActive?.results||[]).map(x=>[x.distribution,Number(x.count||0)])),
          countryCount:(countryCoverage?.results||[]).length,
          locations:[...merged.values()].sort((a,b)=>(b.webSessions+b.appSignals)-(a.webSessions+a.appSignals)).slice(0,40),
          connections:connections?.results || [], events, eventCount5m:Number(eventTotal?.count || 0), previousEventCount5m:Number(previousEventTotal?.count || 0), errorCount5m:Number(errorTotal?.count || 0),
          edgeLocations:[...edgeMap.values()].sort((a,b)=>b.signals-a.signals).slice(0,12),
          windowSeconds:180,eventWindowSeconds:300,updatedAt:new Date().toISOString(),
          privacy:"City and country labels come from Cloudflare request geolocation. Coordinates are approximate and rounded to one decimal degree (~11 km); places without coordinates remain in the place list but are not plotted. No raw IP addresses or visitor identifiers are returned."
        };
        await writeDashboardCache(env, "geo", payload);
        return json(payload, 200, headers);
      } catch (error) {
        const stalePayload = await readDashboardCache(env, "geo", 604800, true);
        if (stalePayload) return json({ ...stalePayload.data, cacheStatus: "stale", cacheAgeSeconds: Math.round(stalePayload.ageSeconds) }, 200, headers);
        return json({ error:"Global network telemetry unavailable" },503,headers);
      }
    }

    if (url.pathname === "/api/activity" && request.method === "GET") {
      try { await verifyFirebaseAdmin(request, env); }
      catch (error) { return json({ error: "Administrator access required" }, 403, headers); }
      const cachedPayload = await readDashboardCache(env, "activity", 180);
      if (cachedPayload) return json(cachedPayload.data, 200, headers);
      const since = Math.floor(Date.now() / 1000) - 30 * 60;
      try {
        const previousSince = since - 30 * 60;
        const [webRows, appRows, webTotals, appTotals, previousWebErrors, previousAppErrors] = await Promise.all([
          env.DB.prepare("SELECT domain, page_path AS page, event_type AS type, event_label AS label, created_at AS at FROM web_events WHERE created_at >= ? ORDER BY created_at DESC LIMIT 40").bind(since).all(),
          env.DB.prepare("SELECT event_type AS type, distribution, app_version, duration_ms, created_at AS at FROM app_events WHERE created_at >= ? AND event_type <> 'app_heartbeat' ORDER BY created_at DESC LIMIT 40").bind(since).all(),
          env.DB.prepare("SELECT COUNT(*) AS total, SUM(CASE WHEN event_type='media_error' THEN 1 ELSE 0 END) AS errors FROM web_events WHERE created_at >= ?").bind(since).first(),
          env.DB.prepare("SELECT COUNT(*) AS total, SUM(CASE WHEN event_type IN ('playback_error','catalogue_error') THEN 1 ELSE 0 END) AS errors FROM app_events WHERE created_at >= ? AND event_type <> 'app_heartbeat'").bind(since).first(),
          env.DB.prepare("SELECT COUNT(*) AS count FROM web_events WHERE created_at >= ? AND created_at < ? AND event_type='media_error'").bind(previousSince, since).first(),
          env.DB.prepare("SELECT COUNT(*) AS count FROM app_events WHERE created_at >= ? AND created_at < ? AND event_type IN ('playback_error','catalogue_error')").bind(previousSince, since).first()
        ]);
        const web = (webRows.results || []).map(x => ({
          source: "website", type: x.type, at: Number(x.at), domain: x.domain,
          page: x.page, label: x.label || "", severity: x.type === "media_error" ? "warning" : "info"
        }));
        const app = (appRows.results || []).map(x => ({
          source: "app", type: x.type, at: Number(x.at),
          distribution: x.distribution || "unknown", version: x.app_version || "",
          durationMs: x.duration_ms == null ? null : Number(x.duration_ms),
          severity: ["playback_error","catalogue_error"].includes(x.type) ? "warning" : "info"
        }));
        const events = web.concat(app).sort((a,b) => b.at - a.at).slice(0,60);
        const websiteCount = Number(webTotals?.total || 0), appCount = Number(appTotals?.total || 0);
        const currentWebErrors = Number(webTotals?.errors || 0);
        const currentAppErrors = Number(appTotals?.errors || 0);
        const previousErrorCount = Number(previousWebErrors?.count || 0) + Number(previousAppErrors?.count || 0);
        const currentErrorCount = currentWebErrors + currentAppErrors;
        const insights = [];
        if (currentErrorCount) insights.push({ level:"warning", title:"Errors detected", detail:currentErrorCount + " website or app error event(s) were recorded in the latest 30-minute window. The feed below shows the most recent events." });
        if (previousErrorCount >= 3 && currentErrorCount >= Math.max(5, previousErrorCount * 2)) insights.push({ level:"warning", title:"Error activity is rising", detail:"The current 30-minute error count is at least twice the previous 30-minute period. This is a signal to investigate, not proof of a platform-wide outage." });
        if (currentWebErrors && !currentAppErrors) insights.push({ level:"warning", title:"Website playback errors", detail:currentWebErrors + " browser media error event(s) were reported. Embedded third-party players may not expose their internal playback errors." });
        if (currentAppErrors && !currentWebErrors) insights.push({ level:"warning", title:"Android app errors", detail:currentAppErrors + " app playback or catalogue error event(s) were reported." });
        if (!events.length) insights.push({ level:"neutral", title:"Quiet period", detail:"No website or app events were recorded in the last 30 minutes. This is not itself an outage." });
        if (websiteCount && appCount) insights.push({ level:"good", title:"Cross-platform activity", detail:"Both website properties and Android app telemetry have reported activity in the last 30 minutes." });
        if (appCount && !websiteCount) insights.push({ level:"neutral", title:"App-only activity", detail:"Android app telemetry is active; no website events were recorded in this window." });
        if (websiteCount && !appCount) insights.push({ level:"neutral", title:"Website-only activity", detail:"Website activity is visible; no Android app events were recorded in this window." });
        const payload = {
          events, insights,
          counts: { total: websiteCount + appCount, website: websiteCount, app: appCount, warnings: currentErrorCount, currentErrors: currentErrorCount, previousErrors: previousErrorCount },
          windowMinutes: 30, generatedAt: new Date().toISOString(),
          privacy: "Anonymous event metadata only. No visitor IDs, install IDs, emails, search phrases or full referrer URLs are returned."
        };
        await writeDashboardCache(env, "activity", payload);
        return json(payload, 200, headers);
      } catch (error) {
        const stalePayload = await readDashboardCache(env, "activity", 604800, true);
        if (stalePayload) return json({ ...stalePayload.data, cacheStatus: "stale", cacheAgeSeconds: Math.round(stalePayload.ageSeconds) }, 200, headers);
        return json({ error: "Live activity query unavailable" }, 503, headers);
      }
    }

    if (url.pathname === "/api/web/stats" && request.method === "GET") {
      try { await verifyFirebaseAdmin(request, env); }
      catch (error) { return json({ error: String(error?.message || "Not authorised") }, 403, headers); }
      const cachedPayload = await readDashboardCache(env, "web-stats", 600);
      if (cachedPayload) return json(cachedPayload.data, 200, headers);
      try {
      const now = Math.floor(Date.now() / 1000);
      const since = now - 86400, weekSince = now - 7 * 86400, monthSince = now - 30 * 86400, liveSince = now - 180;
      const [live, domains, livePages, totals, pages, events, dailyTrend, domainTotals, sources, sourceDomains, topReferrers, topInteractions, hourlyTrend, liveRecent, webAiInsight] = await Promise.all([
        env.DB.prepare("SELECT COUNT(*) AS count FROM web_sessions WHERE last_seen_at >= ?").bind(liveSince).first(),
        env.DB.prepare("SELECT domain, COUNT(*) AS count FROM web_sessions WHERE last_seen_at >= ? GROUP BY domain ORDER BY count DESC").bind(liveSince).all(),
        env.DB.prepare("SELECT domain, page_path AS page, page_title AS title, COUNT(*) AS active FROM web_sessions WHERE last_seen_at >= ? GROUP BY domain, page_path, page_title ORDER BY active DESC LIMIT 18").bind(liveSince).all(),
        env.DB.prepare("SELECT SUM(CASE WHEN event_type='page_view' THEN 1 ELSE 0 END) AS pageViews, SUM(CASE WHEN event_type IN ('content_click','navigation_click','player_open','outbound_click') THEN 1 ELSE 0 END) AS clicks, COUNT(DISTINCT session_hash) AS visitors FROM web_events WHERE created_at >= ?").bind(since).first(),
        env.DB.prepare("SELECT domain, page_path AS page, COUNT(*) AS views, COUNT(DISTINCT session_hash) AS visitors, SUM(CASE WHEN event_type IN ('content_click','navigation_click','player_open','outbound_click') THEN 1 ELSE 0 END) AS actions FROM web_events WHERE event_type='page_view' AND created_at >= ? GROUP BY domain, page_path ORDER BY views DESC LIMIT 18").bind(since).all(),
        env.DB.prepare("SELECT event_type AS type, COUNT(*) AS count FROM web_events WHERE created_at >= ? GROUP BY event_type ORDER BY count DESC").bind(since).all(),
        env.DB.prepare("SELECT utc_day AS day, SUM(CASE WHEN event_type='page_view' THEN 1 ELSE 0 END) AS pageViews, COUNT(DISTINCT session_hash) AS visitors FROM web_events WHERE created_at >= ? GROUP BY utc_day ORDER BY utc_day").bind(monthSince).all(),
        env.DB.prepare("SELECT domain, SUM(CASE WHEN event_type='page_view' THEN 1 ELSE 0 END) AS pageViews, COUNT(DISTINCT session_hash) AS visitors, SUM(CASE WHEN event_type IN ('content_click','navigation_click','player_open','outbound_click') THEN 1 ELSE 0 END) AS clicks FROM web_events WHERE created_at >= ? GROUP BY domain ORDER BY pageViews DESC").bind(weekSince).all(),
        env.DB.prepare("SELECT source_type AS source, COUNT(*) AS visits, COUNT(DISTINCT session_hash) AS visitors FROM web_events WHERE event_type='page_view' AND created_at >= ? GROUP BY source_type ORDER BY visits DESC").bind(weekSince).all(),
        env.DB.prepare("SELECT domain, source_type AS source, COUNT(*) AS visits FROM web_events WHERE event_type='page_view' AND created_at >= ? GROUP BY domain, source_type ORDER BY domain, visits DESC").bind(weekSince).all(),
        env.DB.prepare("SELECT referrer_host AS host, source_type AS source, COUNT(*) AS visits, COUNT(DISTINCT session_hash) AS visitors FROM web_events WHERE event_type='page_view' AND created_at >= ? AND referrer_host IS NOT NULL AND source_type IN ('search','social','referral') GROUP BY referrer_host, source_type ORDER BY visits DESC LIMIT 12").bind(weekSince).all(),
        env.DB.prepare("SELECT domain, event_type AS type, event_label AS label, COUNT(*) AS count FROM web_events WHERE created_at >= ? AND event_type IN ('content_click','navigation_click','player_open','outbound_click') AND event_label IS NOT NULL AND event_label <> '' GROUP BY domain, event_type, event_label ORDER BY count DESC LIMIT 12").bind(weekSince).all(),
        env.DB.prepare("SELECT strftime('%H', datetime(created_at,'unixepoch')) AS hour, SUM(CASE WHEN event_type='page_view' THEN 1 ELSE 0 END) AS pageViews FROM web_events WHERE created_at >= ? GROUP BY hour ORDER BY hour").bind(since).all(),
        env.DB.prepare("SELECT domain, page_path AS page, event_type AS type, created_at AS at FROM web_events WHERE created_at >= ? ORDER BY created_at DESC LIMIT 14").bind(now - 900).all(),
        env.DB.prepare("SELECT summary, model, utc_day, created_at FROM web_ai_insights ORDER BY utc_day DESC LIMIT 1").first()
      ]);
      const payload = {
        liveVisitors: Number(live?.count || 0), liveWindowSeconds: 180,
        activeByDomain: domains?.results || [], activeByPage: livePages?.results || [],
        last24Hours: { pageViews: Number(totals?.pageViews || 0), clicks: Number(totals?.clicks || 0), uniqueSessions: Number(totals?.visitors || 0) },
        topPages: pages?.results || [], eventBreakdown: events?.results || [],
        sevenDayTrend: dailyTrend?.results || [], domainComparison: domainTotals?.results || [],
        trafficSources: sources?.results || [], sourceByDomain: sourceDomains?.results || [],
        topReferrers: topReferrers?.results || [], topInteractions: topInteractions?.results || [],
        hourlyTrend: hourlyTrend?.results || [], liveActivity: liveRecent?.results || [],
        aiInsight: webAiInsight?.summary || null, aiInsightModel: webAiInsight?.model || null, aiInsightDay: webAiInsight?.utc_day || null,
        updatedAt: new Date().toISOString(),
        privacy: "Aggregate activity only. Session identifiers are hashed; referrer URLs and query strings are not stored."
      };
        await writeDashboardCache(env, "web-stats", payload);
        return json(payload, 200, headers);
      } catch (error) {
        const stalePayload = await readDashboardCache(env, "web-stats", 604800, true);
        if (stalePayload) return json({ ...stalePayload.data, cacheStatus: "stale", cacheAgeSeconds: Math.round(stalePayload.ageSeconds) }, 200, headers);
        return json({ error: "Website statistics temporarily unavailable" }, 503, headers);
      }
    }
    if ((url.pathname === "/api/stats" || url.pathname === "/api/stats/public") && request.method === "GET") {
      // The public endpoint exposes aggregate telemetry only; the original admin endpoint remains protected.
      if (url.pathname === "/api/stats") {
        try { await verifyFirebaseAdmin(request, env); }
        catch (error) { return json({ error: String(error?.message || "Not authorised") }, 403, headers); }
      }
      try {
      const now = Math.floor(Date.now() / 1000);
      const cachedPayload = await readDashboardCache(env, "app-stats", 60);
      if (cachedPayload) return json(cachedPayload.data, 200, headers);
      const utcDay = new Date(now * 1000).toISOString().slice(0, 10);
      const appWeekSince = now - 7 * 86400;
      const [active, activeByDistribution, daily, downloads, installations, installsByDistribution, events, versions, downloadSources, aiInsight, appHourlyTrend, appDailyTrend, variantSignals, latestVariantBuilds, appEventSignals, heartbeatSignals] = await Promise.all([
        env.DB.prepare("SELECT COUNT(*) AS count FROM active_installs WHERE last_seen_at >= ?").bind(now - 300).first(),
        env.DB.prepare("SELECT COALESCE(ir.distribution,'unknown') AS distribution, COUNT(*) AS count FROM active_installs ai LEFT JOIN install_registry ir ON ir.install_hash=ai.install_hash WHERE ai.last_seen_at >= ? GROUP BY COALESCE(ir.distribution,'unknown')").bind(now - 300).all(),
        env.DB.prepare("SELECT COUNT(*) AS count FROM download_events WHERE utc_day = ? AND event_type IN ('apk_click','apk_download_redirect')").bind(utcDay).first(),
        githubApkDownloads().catch(() => null),
        env.DB.prepare("SELECT COUNT(*) AS count FROM install_registry").first(),
        env.DB.prepare("SELECT COALESCE(distribution,'unknown') AS distribution, COUNT(*) AS count FROM install_registry GROUP BY COALESCE(distribution,'unknown')").all(),
        env.DB.prepare("SELECT event_type, COALESCE(distribution,'unknown') AS distribution, COUNT(*) AS count, AVG(duration_ms) AS avg_duration_ms FROM app_events WHERE utc_day = ? AND event_type <> 'app_heartbeat' GROUP BY event_type, COALESCE(distribution,'unknown')").bind(utcDay).all(),
        env.DB.prepare("SELECT COALESCE(distribution,'unknown') AS distribution, app_version, app_version_code, COUNT(*) AS installations FROM install_registry WHERE app_version IS NOT NULL GROUP BY COALESCE(distribution,'unknown'), app_version, app_version_code ORDER BY installations DESC LIMIT 10").all(),
        env.DB.prepare("SELECT source, COUNT(*) AS count FROM download_events WHERE utc_day = ? GROUP BY source ORDER BY count DESC").bind(utcDay).all(),
        env.DB.prepare("SELECT summary, model, utc_day, created_at FROM ai_insights ORDER BY utc_day DESC LIMIT 1").first(),
        env.DB.prepare("SELECT strftime('%H', datetime(created_at,'unixepoch')) AS hour, event_type, COUNT(*) AS count FROM app_events WHERE created_at >= ? AND event_type <> 'app_heartbeat' GROUP BY hour, event_type ORDER BY hour, event_type").bind(now - 86400).all(),
        env.DB.prepare("SELECT utc_day AS day, event_type, COUNT(*) AS count FROM app_events WHERE created_at >= ? AND event_type <> 'app_heartbeat' GROUP BY utc_day, event_type ORDER BY utc_day, event_type").bind(appWeekSince).all(),
        env.DB.prepare("SELECT COALESCE(distribution,'unknown') AS distribution, COUNT(*) AS installations, MAX(last_seen_at) AS lastHeartbeatAt, MAX(android_sdk) AS maxAndroidSdk FROM install_registry GROUP BY COALESCE(distribution,'unknown') ORDER BY distribution").all(),
        env.DB.prepare("SELECT distribution, app_version AS appVersion, app_version_code AS appVersionCode, android_sdk AS androidSdk, last_seen_at AS lastHeartbeatAt FROM install_registry i WHERE install_hash = (SELECT install_hash FROM install_registry WHERE COALESCE(distribution,'unknown') = COALESCE(i.distribution,'unknown') ORDER BY last_seen_at DESC LIMIT 1)").all(),
        env.DB.prepare("SELECT COALESCE(distribution,'unknown') AS distribution, MAX(created_at) AS lastEventAt, SUM(CASE WHEN created_at >= ? THEN 1 ELSE 0 END) AS events24h FROM app_events WHERE event_type <> 'app_heartbeat' GROUP BY COALESCE(distribution,'unknown')").bind(now - 86400).all(),
        env.DB.prepare("SELECT COALESCE(distribution,'unknown') AS distribution, COUNT(DISTINCT install_hash) AS activeSignals, SUM(CASE WHEN event_type='app_heartbeat' THEN 1 ELSE 0 END) AS heartbeats, MAX(created_at) AS lastSignalAt FROM app_events WHERE created_at >= ? AND event_type IN ('app_heartbeat','app_foreground') GROUP BY COALESCE(distribution,'unknown')").bind(now - 300).all()
      ]);
      const payload = {
        totalDownloads: downloads?.totalDownloads ?? null,
        downloadsToday: Number(daily?.count || 0),
        activeUsers: Number(active?.count || 0),
        activeByDistribution: activeByDistribution?.results || [],
        totalInstallations: Number(installations?.count || 0),
        installsByDistribution: installsByDistribution?.results || [],
        todayEvents: events?.results || [],
        installedVersions: versions?.results || [],
        downloadSources: downloadSources?.results || [],
        appHourlyTrend: appHourlyTrend?.results || [],
        appDailyTrend: appDailyTrend?.results || [],
        variantSignals: variantSignals?.results || [],
        latestVariantBuilds: latestVariantBuilds?.results || [],
        appEventSignals: appEventSignals?.results || [],
        heartbeatSignals: heartbeatSignals?.results || [],
        aiInsight: aiInsight?.summary || null,
        aiInsightModel: aiInsight?.model || null,
        aiInsightDay: aiInsight?.utc_day || null,
        updatedAt: new Date().toISOString(),
        activeWindowSeconds: 300,
        heartbeatIntervalSeconds: 240,
        totalDownloadsSource: "GitHub APK release asset download counts",
        downloadsTodaySource: "APK download redirects and legacy clicks today (UTC)",
        totalDownloadsAvailable: downloads !== null
      };
        await writeDashboardCache(env, "app-stats", payload);
        return json(payload, 200, headers);
      } catch (error) {
        const stalePayload = await readDashboardCache(env, "app-stats", 604800, true);
        if (stalePayload) return json({ ...stalePayload.data, cacheStatus: "stale", cacheAgeSeconds: Math.round(stalePayload.ageSeconds) }, 200, headers);
        return json({ error: "App statistics temporarily unavailable" }, 503, headers);
      }
    }
    return json({ error: "Not found" }, 404, headers);
  },
  async scheduled(controller, env, ctx) {
    ctx.waitUntil((async () => {
      const now = Math.floor(Date.now() / 1000);
      const retentionCutoff = now - 90 * 86400;
      await env.DB.batch([
        env.DB.prepare("DELETE FROM app_events WHERE created_at < ?").bind(retentionCutoff),
        env.DB.prepare("DELETE FROM download_events WHERE created_at < ?").bind(retentionCutoff),
        env.DB.prepare("DELETE FROM active_installs WHERE last_seen_at < ?").bind(now - 86400),
        env.DB.prepare("DELETE FROM web_events WHERE created_at < ?").bind(retentionCutoff),
        env.DB.prepare("DELETE FROM web_sessions WHERE last_seen_at < ?").bind(now - 86400)
      ]);

      const reportDay = new Date((now - 86400) * 1000).toISOString().slice(0, 10);
      const [eventRows, downloadRows, installTotal, webTotals, webPages, webSources, webActions] = await Promise.all([
        env.DB.prepare("SELECT event_type, COUNT(*) AS count, AVG(duration_ms) AS avg_duration_ms, COUNT(DISTINCT install_hash) AS unique_installs FROM app_events WHERE utc_day = ? AND event_type <> 'app_heartbeat' GROUP BY event_type").bind(reportDay).all(),
        env.DB.prepare("SELECT source, COUNT(*) AS count FROM download_events WHERE utc_day = ? GROUP BY source").bind(reportDay).all(),
        env.DB.prepare("SELECT COUNT(*) AS count FROM install_registry").first(),
        env.DB.prepare("SELECT COUNT(*) AS events, SUM(CASE WHEN event_type='page_view' THEN 1 ELSE 0 END) AS pageViews, COUNT(DISTINCT session_hash) AS sessions FROM web_events WHERE utc_day = ?").bind(reportDay).first(),
        env.DB.prepare("SELECT domain, page_path AS page, COUNT(*) AS views, COUNT(DISTINCT session_hash) AS sessions FROM web_events WHERE utc_day = ? AND event_type='page_view' GROUP BY domain, page_path ORDER BY views DESC LIMIT 8").bind(reportDay).all(),
        env.DB.prepare("SELECT source_type AS source, COUNT(*) AS visits FROM web_events WHERE utc_day = ? AND event_type='page_view' GROUP BY source_type ORDER BY visits DESC").bind(reportDay).all(),
        env.DB.prepare("SELECT event_type AS type, COUNT(*) AS count FROM web_events WHERE utc_day = ? AND event_type IN ('content_click','navigation_click','player_open','media_start','media_error','site_search') GROUP BY event_type").bind(reportDay).all()
      ]);
      const report = {
        day: reportDay,
        totalInstallations: Number(installTotal?.count || 0),
        appEvents: eventRows?.results || [],
        downloadSources: downloadRows?.results || []
      };

      try {
        const generated = await env.AI.run("@cf/zai-org/glm-4.7-flash", {
          messages: [
            {
              role: "system",
              content: "You are Cloud TV's operations analyst. Analyze only the supplied aggregate metrics. Give a concise factual daily report with: overall health, notable changes or risks, and up to three practical next actions. Never invent missing baselines or claim causation. If the sample is small, explicitly say so. Do not request personal data. Maximum 140 words."
            },
            { role: "user", content: "Prepare Cloud TV's daily operations insight from these anonymous aggregate metrics: " + JSON.stringify(report) }
          ],
          max_completion_tokens: 220,
          temperature: 0.2
        });
        const summary = String(generated?.response || generated?.choices?.[0]?.message?.content || "").trim().slice(0, 3000);
        if (summary) {
          await env.DB.prepare(
            "INSERT INTO ai_insights (utc_day, summary, model, created_at) VALUES (?, ?, ?, ?) " +
            "ON CONFLICT(utc_day) DO UPDATE SET summary = excluded.summary, model = excluded.model, created_at = excluded.created_at"
          ).bind(reportDay, summary, "@cf/zai-org/glm-4.7-flash", now).run();
        }
      } catch (error) {
        console.warn("Daily AI insight unavailable; aggregate statistics remain available.", String(error?.message || error));
      }
      try {
        const webReport = {
          day: reportDay,
          totalPageViews: Number(webTotals?.pageViews || 0),
          uniqueSessions: Number(webTotals?.sessions || 0),
          totalTrackedEvents: Number(webTotals?.events || 0),
          leadingPages: webPages?.results || [],
          discoverySources: webSources?.results || [],
          engagementSignals: webActions?.results || []
        };
        const generatedWeb = await env.AI.run("@cf/zai-org/glm-4.7-flash", {
          messages: [
            {
              role: "system",
              content: "You are Cloud TV's audience intelligence analyst. Analyze only the supplied anonymous aggregate website metrics across four separate properties. Give a concise factual briefing: traffic pattern, leading content, discovery source mix, notable engagement or playback signals, and up to three practical next actions. Do not invent trends or causation. Explicitly flag small samples and missing data. Do not identify people. Maximum 160 words."
            },
            { role: "user", content: "Prepare the daily four-property Cloud TV audience briefing from these aggregate metrics: " + JSON.stringify(webReport) }
          ],
          max_completion_tokens: 260,
          temperature: 0.2
        });
        const webSummary = String(generatedWeb?.response || generatedWeb?.choices?.[0]?.message?.content || "").trim().slice(0, 4000);
        if (webSummary) {
          await env.DB.prepare(
            "INSERT INTO web_ai_insights (utc_day, summary, model, created_at) VALUES (?, ?, ?, ?) " +
            "ON CONFLICT(utc_day) DO UPDATE SET summary = excluded.summary, model = excluded.model, created_at = excluded.created_at"
          ).bind(reportDay, webSummary, "@cf/zai-org/glm-4.7-flash", now).run();
        }
      } catch (error) {
        console.warn("Daily website AI insight unavailable; live audience analytics remain available.", String(error?.message || error));
      }
    })());
  }
};