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
    headers["Access-Control-Allow-Headers"] = "Content-Type";
    headers["Access-Control-Max-Age"] = "86400";
  }
  return headers;
}

function json(data, status, headers) {
  return new Response(JSON.stringify(data), { status, headers });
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
        if (/^CloudTV-App(?:-[\w.-]+)?\.apk$/i.test(String(asset.name || ""))) total += Number(asset.download_count || 0);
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
      const installHash = await hashInstallId(installId);
      const now = Math.floor(Date.now() / 1000);
      await env.DB.prepare(
        "INSERT INTO active_installs (install_hash, first_seen_at, last_seen_at) VALUES (?, ?, ?) " +
        "ON CONFLICT(install_hash) DO UPDATE SET last_seen_at = excluded.last_seen_at " +
        "WHERE active_installs.last_seen_at < excluded.last_seen_at - 180"
      ).bind(installHash, now, now).run();
      await env.DB.prepare(
        "INSERT INTO install_registry (install_hash, first_seen_at, last_seen_at, app_version, app_version_code, android_sdk) " +
        "VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT(install_hash) DO UPDATE SET " +
        "last_seen_at = excluded.last_seen_at, app_version = excluded.app_version, " +
        "app_version_code = excluded.app_version_code, android_sdk = excluded.android_sdk " +
        "WHERE install_registry.app_version IS NOT excluded.app_version " +
        "OR install_registry.app_version_code IS NOT excluded.app_version_code " +
        "OR install_registry.android_sdk IS NOT excluded.android_sdk"
      ).bind(installHash, now, now, appVersion || null, appVersionCode, androidSdk).run();
      return json({ ok: true }, 200, headers);
    }

    if (url.pathname === "/api/event" && request.method === "POST") {
      let body;
      try { body = await request.json(); } catch { return json({ error: "Invalid JSON" }, 400, headers); }
      const installId = String(body?.installId || "");
      const allowedEvents = new Set(["app_foreground", "catalogue_refresh", "catalogue_error", "playback_start", "playback_error"]);
      const eventType = String(body?.eventType || "");
      if (!/^[A-Za-z0-9_-]{20,80}$/.test(installId) || !allowedEvents.has(eventType)) {
        return json({ error: "Invalid analytics event" }, 400, headers);
      }
      const appVersion = String(body?.appVersion || "").slice(0, 24);
      const appVersionCode = Number.isInteger(Number(body?.appVersionCode)) ? Math.max(0, Math.min(2147483647, Number(body.appVersionCode))) : null;
      const durationMs = Number.isFinite(Number(body?.durationMs)) ? Math.max(0, Math.min(600000, Math.round(Number(body.durationMs)))) : null;
      const installHash = await hashInstallId(installId);
      const now = Math.floor(Date.now() / 1000);
      const utcDay = new Date(now * 1000).toISOString().slice(0, 10);
      await env.DB.prepare(
        "INSERT INTO app_events (install_hash, created_at, utc_day, event_type, app_version, app_version_code, duration_ms) VALUES (?, ?, ?, ?, ?, ?, ?)"
      ).bind(installHash, now, utcDay, eventType, appVersion || null, appVersionCode, durationMs).run();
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

    if (url.pathname === "/api/stats" && request.method === "GET") {
      const now = Math.floor(Date.now() / 1000);
      const utcDay = new Date(now * 1000).toISOString().slice(0, 10);
      const [active, daily, downloads, installations, events, versions, downloadSources, aiInsight] = await Promise.all([
        env.DB.prepare("SELECT COUNT(*) AS count FROM active_installs WHERE last_seen_at >= ?").bind(now - 300).first(),
        env.DB.prepare("SELECT COUNT(*) AS count FROM download_events WHERE utc_day = ? AND event_type IN ('apk_click','apk_download_redirect')").bind(utcDay).first(),
        githubApkDownloads().catch(() => null),
        env.DB.prepare("SELECT COUNT(*) AS count FROM install_registry").first(),
        env.DB.prepare("SELECT event_type, COUNT(*) AS count, AVG(duration_ms) AS avg_duration_ms FROM app_events WHERE utc_day = ? GROUP BY event_type").bind(utcDay).all(),
        env.DB.prepare("SELECT app_version, app_version_code, COUNT(*) AS installations FROM install_registry WHERE app_version IS NOT NULL GROUP BY app_version, app_version_code ORDER BY installations DESC LIMIT 5").all(),
        env.DB.prepare("SELECT source, COUNT(*) AS count FROM download_events WHERE utc_day = ? GROUP BY source ORDER BY count DESC").bind(utcDay).all(),
        env.DB.prepare("SELECT summary, model, utc_day, created_at FROM ai_insights ORDER BY utc_day DESC LIMIT 1").first()
      ]);
      return json({
        totalDownloads: downloads?.totalDownloads ?? null,
        downloadsToday: Number(daily?.count || 0),
        activeUsers: Number(active?.count || 0),
        totalInstallations: Number(installations?.count || 0),
        todayEvents: events?.results || [],
        installedVersions: versions?.results || [],
        downloadSources: downloadSources?.results || [],
        aiInsight: aiInsight?.summary || null,
        aiInsightModel: aiInsight?.model || null,
        aiInsightDay: aiInsight?.utc_day || null,
        updatedAt: new Date().toISOString(),
        activeWindowSeconds: 300,
        totalDownloadsSource: "GitHub APK release asset download counts",
        downloadsTodaySource: "APK download redirects and legacy clicks today (UTC)",
        totalDownloadsAvailable: downloads !== null
      }, 200, headers);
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
        env.DB.prepare("DELETE FROM active_installs WHERE last_seen_at < ?").bind(now - 86400)
      ]);

      const reportDay = new Date((now - 60) * 1000).toISOString().slice(0, 10);
      const [eventRows, downloadRows, installTotal] = await Promise.all([
        env.DB.prepare("SELECT event_type, COUNT(*) AS count, AVG(duration_ms) AS avg_duration_ms, COUNT(DISTINCT install_hash) AS unique_installs FROM app_events WHERE utc_day = ? GROUP BY event_type").bind(reportDay).all(),
        env.DB.prepare("SELECT source, COUNT(*) AS count FROM download_events WHERE utc_day = ? GROUP BY source").bind(reportDay).all(),
        env.DB.prepare("SELECT COUNT(*) AS count FROM install_registry").first()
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
    })());
  }
};
