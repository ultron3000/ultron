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
        if (/\.apk$/i.test(String(asset.name || ""))) total += Number(asset.download_count || 0);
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
      return json({ ok: true, service: "cloudtv-stats" }, 200, headers);
    }

    if (url.pathname === "/api/heartbeat" && request.method === "POST") {
      let body;
      try { body = await request.json(); } catch { return json({ error: "Invalid JSON" }, 400, headers); }
      const installId = String(body?.installId || "");
      if (!/^[A-Za-z0-9_-]{20,80}$/.test(installId)) {
        return json({ error: "A valid anonymous installation ID is required" }, 400, headers);
      }
      const installHash = await hashInstallId(installId);
      const now = Math.floor(Date.now() / 1000);
      await env.DB.prepare(
        "INSERT INTO active_installs (install_hash, first_seen_at, last_seen_at) VALUES (?, ?, ?) " +
        "ON CONFLICT(install_hash) DO UPDATE SET last_seen_at = excluded.last_seen_at " +
        "WHERE active_installs.last_seen_at < excluded.last_seen_at - 45"
      ).bind(installHash, now, now).run();
      await env.DB.prepare("DELETE FROM active_installs WHERE last_seen_at < ?").bind(now - 86400).run();
      return json({ ok: true }, 200, headers);
    }

    if (url.pathname === "/api/download" && request.method === "POST") {
      const now = Math.floor(Date.now() / 1000);
      const utcDay = new Date(now * 1000).toISOString().slice(0, 10);
      await env.DB.prepare(
        "INSERT INTO download_events (created_at, utc_day, event_type) VALUES (?, ?, 'apk_click')"
      ).bind(now, utcDay).run();
      return json({ ok: true }, 202, headers);
    }

    if (url.pathname === "/api/stats" && request.method === "GET") {
      const now = Math.floor(Date.now() / 1000);
      const utcDay = new Date(now * 1000).toISOString().slice(0, 10);
      const [active, daily, downloads] = await Promise.all([
        env.DB.prepare("SELECT COUNT(*) AS count FROM active_installs WHERE last_seen_at >= ?").bind(now - 300).first(),
        env.DB.prepare("SELECT COUNT(*) AS count FROM download_events WHERE utc_day = ? AND event_type = 'apk_click'").bind(utcDay).first(),
        githubApkDownloads().catch(() => null)
      ]);
      return json({
        totalDownloads: downloads?.totalDownloads ?? null,
        downloadsToday: Number(daily?.count || 0),
        activeUsers: Number(active?.count || 0),
        updatedAt: new Date().toISOString(),
        activeWindowSeconds: 300,
        totalDownloadsSource: "GitHub APK release asset download counts",
        downloadsTodaySource: "APK download button clicks today (UTC)",
        totalDownloadsAvailable: downloads !== null
      }, 200, headers);
    }

    return json({ error: "Not found" }, 404, headers);
  }
};
