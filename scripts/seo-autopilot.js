#!/usr/bin/env node
"use strict";

/*
 * Cloud TV SEO Autopilot
 * - Builds one independent sitemap per verified host.
 * - Submits each sitemap to its matching Search Console property.
 * - Reads a 28-day Search Console performance snapshot.
 * Uses Node.js built-ins only; no paid services or third-party packages.
 */

const fs = require("node:fs");
const path = require("node:path");
const crypto = require("node:crypto");
const { execFileSync } = require("node:child_process");

const ROOT = path.resolve(__dirname, "..");
const OUTPUT = path.join(ROOT, ".seo-generated");
const SITEMAP_NAME = {
  "cloudtv.store": "sitemap-cloudtv-store.xml",
  "cloudtv.site.je": "sitemap-cloudtv-site-je.xml",
  "cloudtv.free.je": "sitemap-cloudtv-free-je.xml",
  "ultron3000.infinityfree.me": "sitemap-ultron3000-infinityfree-me.xml"
};
const PROPERTIES = [
  { host: "cloudtv.store", siteUrl: "https://cloudtv.store/" },
  { host: "cloudtv.site.je", siteUrl: "sc-domain:cloudtv.site.je" },
  { host: "cloudtv.free.je", siteUrl: "sc-domain:cloudtv.free.je" },
  { host: "ultron3000.infinityfree.me", siteUrl: "https://ultron3000.infinityfree.me/" }
];
const EXCLUDED = new Set([
  "404.html", "app-player.html", "body.html", "cloud.html",
  "player.html", "search.html", "search1.html", "test.html",
  "tv.html",
  "upload.html"
]);

function log(message) {
  process.stdout.write("[Cloud TV SEO] " + message + "\n");
}
function xmlEscape(value) {
  return String(value).replace(/&/g, "&amp;").replace(/</g, "&lt;")
    .replace(/>/g, "&gt;").replace(/"/g, "&quot;").replace(/'/g, "&apos;");
}
function getHtmlFiles() {
  const raw = execFileSync("git", ["ls-files", "-z", "--", "*.html"], {
    cwd: ROOT, encoding: "utf8"
  });
  return raw.split("\0").filter(Boolean).map(p => p.replace(/\\/g, "/"))
    .filter(p => !p.startsWith("."))
    .filter(p => !p.startsWith("admin/") && !p.startsWith("android/"))
    .filter(p => !EXCLUDED.has(path.posix.basename(p).toLowerCase()))
    .filter(p => fs.existsSync(path.join(ROOT, p)))
    .filter(p => {
      const html = fs.readFileSync(path.join(ROOT, p), "utf8");
      return !/<meta\b[^>]*(?:name|property)\s*=\s*["']robots["'][^>]*content\s*=\s*["'][^"']*noindex/i.test(html) &&
        !/<meta\b[^>]*content\s*=\s*["'][^"']*noindex[^"']*["'][^>]*(?:name|property)\s*=\s*["']robots["']/i.test(html);
    })
    .sort();
}
function pageUrl(host, file) {
  if (file === "index.html") return "https://" + host + "/";
  const encoded = file.split("/").map(encodeURIComponent).join("/");
  return "https://" + host + "/" + encoded;
}
function getSeriesCoverage(host, files) {
  const indexPath = path.join(ROOT, "universal-search-index.json");
  if (!fs.existsSync(indexPath)) {
    log(host + ": searchable catalogue is not present; sitemap coverage is based on tracked HTML pages.");
    return;
  }
  const index = JSON.parse(fs.readFileSync(indexPath, "utf8"));
  if (!Array.isArray(index.records)) throw new Error("universal-search-index.json has no records array.");
  const tracked = new Set(files.map(file => file.toLowerCase()));
  const covered = new Set();
  let excluded = 0;
  let unresolved = 0;
  for (const record of index.records) {
    if (!record || String(record.type || "").toLowerCase() !== "series" || !record.url) continue;
    let parsed;
    try { parsed = new URL(record.url, "https://" + host + "/"); } catch (_) { unresolved++; continue; }
    if (parsed.hostname !== host && parsed.hostname !== "cloudtv.store") { unresolved++; continue; }
    let candidate;
    try { candidate = decodeURIComponent(parsed.pathname).replace(/^\\/+/, ""); }
    catch (_) { unresolved++; continue; }
    if (EXCLUDED.has(path.posix.basename(candidate).toLowerCase())) { excluded++; continue; }
    if (!candidate.toLowerCase().endsWith(".html")) candidate += ".html";
    if (tracked.has(candidate.toLowerCase())) covered.add(candidate);
    else unresolved++;
  }
  log(host + ": " + covered.size + " distinct catalogue series pages resolve to tracked HTML; " +
    excluded + " utility/template records and " + unresolved + " external or unmatched records are excluded.");
}

function buildSitemaps() {
  const files = getHtmlFiles();
  if (!files.length) throw new Error("No tracked HTML pages were found; refusing to publish an empty sitemap.");
  if (files.length > 50000) throw new Error("More than 50,000 HTML pages; sitemap index support is required.");
  fs.mkdirSync(OUTPUT, { recursive: true });

  const result = {};
  for (const property of PROPERTIES) {
    getSeriesCoverage(property.host, files);
    // Only submit real, independently indexable HTML documents. Query-string
    // variants of movies.html and tv.html share their parent page/canonical and
    // are not separate SEO landing pages.
    const urls = [...new Set(files.map(file => pageUrl(property.host, file)))];
    if (urls.length > 50000) throw new Error("More than 50,000 URLs for " + property.host + "; sitemap index support is required.");
    const body = '<?xml version="1.0" encoding="UTF-8"?>\n' +
      '<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">\n' +
      urls.map(url => "  <url><loc>" + xmlEscape(url) + "</loc></url>").join("\n") +
      "\n</urlset>\n";
    const outputPath = path.join(OUTPUT, SITEMAP_NAME[property.host]);
    fs.writeFileSync(outputPath, body, "utf8");
    result[property.host] = { path: outputPath, sitemapUrl: "https://" + property.host + "/" + SITEMAP_NAME[property.host], count: urls.length };
    log(property.host + ": generated " + urls.length + " canonical HTML URLs; movie/channel query variants excluded.");
  }
  return result;
}

function base64url(value) {
  return Buffer.from(value).toString("base64").replace(/=/g, "").replace(/\+/g, "-").replace(/\//g, "_");
}
async function getAccessToken() {
  const raw = process.env.GSC_SERVICE_ACCOUNT_JSON;
  if (!raw) throw new Error("Missing GSC_SERVICE_ACCOUNT_JSON GitHub Actions secret.");
  const account = JSON.parse(raw);
  if (!account.client_email || !account.private_key || !account.project_id) {
    throw new Error("The service-account JSON is missing required fields.");
  }
  const now = Math.floor(Date.now() / 1000);
  const header = base64url(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const claims = base64url(JSON.stringify({
    iss: account.client_email,
    scope: "https://www.googleapis.com/auth/webmasters",
    aud: "https://oauth2.googleapis.com/token",
    iat: now,
    exp: now + 3600
  }));
  const unsigned = header + "." + claims;
  const signer = crypto.createSign("RSA-SHA256");
  signer.update(unsigned);
  signer.end();
  const assertion = unsigned + "." + signer.sign(account.private_key, "base64url");
  const response = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    signal: AbortSignal.timeout(15000),
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion
    })
  });
  const payload = await response.json();
  if (!response.ok || !payload.access_token) {
    throw new Error("Google OAuth token request failed (" + response.status + "): " + JSON.stringify(payload));
  }
  return payload.access_token;
}
async function googleRequest(url, token, options) {
  const response = await fetch(url, {
    ...options,
    signal: AbortSignal.timeout(15000),
    headers: { authorization: "Bearer " + token, ...(options && options.headers || {}) }
  });
  const body = await response.text();
  if (!response.ok) throw new Error("Google API " + response.status + " for " + url + ": " + body.slice(0, 1200));
  if (!body) return {};
  try { return JSON.parse(body); } catch (_) { return { raw: body }; }
}
function isoDate(date) {
  return date.toISOString().slice(0, 10);
}
async function submitAndReport() {
  const generated = {};
  for (const property of PROPERTIES) {
    const filePath = path.join(OUTPUT, SITEMAP_NAME[property.host]);
    if (!fs.existsSync(filePath)) throw new Error("Missing generated sitemap for " + property.host);
    generated[property.host] = {
      sitemapUrl: "https://" + property.host + "/" + SITEMAP_NAME[property.host],
      count: (fs.readFileSync(filePath, "utf8").match(/<url>/g) || []).length
    };
  }

  const token = await getAccessToken();
  const sites = await googleRequest("https://www.googleapis.com/webmasters/v3/sites", token, { method: "GET" });
  const owned = new Set((sites.siteEntry || []).map(entry => entry.siteUrl));
  for (const property of PROPERTIES) {
    if (!owned.has(property.siteUrl)) {
      throw new Error("Search Console API does not list the expected property for " + property.host +
        ". Expected exact property: " + property.siteUrl + ". Check service-account Owner access.");
    }
  }

  const end = new Date(Date.now() - 3 * 86400000);
  const start = new Date(end.getTime() - 27 * 86400000);
  const report = {
    generatedAt: new Date().toISOString(),
    reportingWindow: { startDate: isoDate(start), endDate: isoDate(end), note: "Search Console data is delayed; the latest three days are excluded." },
    domains: []
  };

  for (const property of PROPERTIES) {
    const sitemapUrl = generated[property.host].sitemapUrl;
    const submitUrl = "https://www.googleapis.com/webmasters/v3/sites/" +
      encodeURIComponent(property.siteUrl) + "/sitemaps/" + encodeURIComponent(sitemapUrl);
    await googleRequest(submitUrl, token, { method: "PUT" });
    log("Google accepted sitemap submission for " + property.host + " (" + generated[property.host].count + " URLs)");

    // Read back Google's processing metadata immediately after submission.
    try {
      const status = await googleRequest(submitUrl, token, { method: "GET" });
      log("Google sitemap status for " + property.host + ": " + JSON.stringify({
        isPending: status.isPending,
        lastSubmitted: status.lastSubmitted,
        lastDownloaded: status.lastDownloaded,
        warnings: status.warnings,
        errors: status.errors,
        contents: status.contents
      }));
    } catch (error) {
      log("Sitemap was accepted for " + property.host + ", but its immediate status could not yet be read: " + error.message);
    }

    const analyticsUrl = "https://www.googleapis.com/webmasters/v3/sites/" +
      encodeURIComponent(property.siteUrl) + "/searchAnalytics/query";
    const queryAnalytics = async dimensions => {
      try {
        return await googleRequest(analyticsUrl, token, {
          method: "POST",
          headers: { "content-type": "application/json" },
          body: JSON.stringify({
            startDate: isoDate(start),
            endDate: isoDate(end),
            dimensions,
            rowLimit: 1000
          })
        });
      } catch (error) {
        log("Performance query warning for " + property.host + " (" + dimensions.join(",") + "): " + error.message);
        return { rows: [] };
      }
    };
    const [aggregate, pageMetrics, queryMetrics, countryMetrics, deviceMetrics, dailyMetrics] = await Promise.all([
      queryAnalytics([]), queryAnalytics(["page"]), queryAnalytics(["query"]),
      queryAnalytics(["country"]), queryAnalytics(["device"]), queryAnalytics(["date"])
    ]);
    const row = aggregate && aggregate.rows && aggregate.rows[0] || {};
    const metricRows = (response, key) => (response.rows || []).map(item => ({
      [key]: item.keys && item.keys[0] || "",
      clicks: item.clicks || 0, impressions: item.impressions || 0,
      ctr: item.ctr || 0, position: item.position || 0
    }));
    report.domains.push({
      host: property.host,
      property: property.siteUrl,
      sitemap: sitemapUrl,
      submittedUrls: generated[property.host].count,
      clicks: row.clicks || 0,
      impressions: row.impressions || 0,
      ctr: row.ctr || 0,
      averagePosition: row.position || 0,
      topPages: metricRows(pageMetrics, "page"),
      topQueries: metricRows(queryMetrics, "query"),
      countries: metricRows(countryMetrics, "country"),
      devices: metricRows(deviceMetrics, "device"),
      dailyTrend: metricRows(dailyMetrics, "date")
    });
  }

  const reportPath = path.join(OUTPUT, "search-console-performance.json");
  fs.writeFileSync(reportPath, JSON.stringify(report, null, 2) + "\n", "utf8");
  log("Completed all four sitemap submissions and saved the Search Console performance snapshot.");
  for (const item of report.domains) {
    log(item.host + " | clicks " + item.clicks + " | impressions " + item.impressions +
      " | CTR " + (item.ctr * 100).toFixed(2) + "% | avg position " + item.averagePosition.toFixed(1));
  }
}

async function inspectSubmittedUrls(token) {
  const output = [];
  const delay = ms => new Promise(resolve => setTimeout(resolve, ms));
  for (const property of PROPERTIES) {
    const sitemapPath = path.join(OUTPUT, SITEMAP_NAME[property.host]);
    const xml = fs.readFileSync(sitemapPath, "utf8");
    const urls = [...xml.matchAll(/<loc>([\s\S]*?)<\/loc>/g)].map(match =>
      match[1].replace(/&amp;/g, "&").replace(/&lt;/g, "<").replace(/&gt;/g, ">")
        .replace(/&quot;/g, '"').replace(/&apos;/g, "'")
    );
    const day = Math.floor(Date.now() / 86400000);
    const sitemapSet = new Set(urls);
    const pickRotating = (items, count, offset) => {
      const unique = [...new Set(items)];
      if (!unique.length) return [];
      const limit = Math.min(count, unique.length);
      const start = (day * Math.max(1, offset)) % unique.length;
      return Array.from({ length: limit }, (_, i) => unique[(start + i) % unique.length]);
    };
    const movieUrls = urls.filter(url => /\/movies\.html$/i.test(url));
    const channelUrls = [];
    const seriesUrls = [];
    try {
      const searchIndex = JSON.parse(fs.readFileSync(path.join(ROOT, "universal-search-index.json"), "utf8"));
      for (const record of searchIndex.records || []) {
        if (String(record.type || "").toLowerCase() !== "series" || !record.url) continue;
        let candidate;
        try {
          const parsed = new URL(record.url, "https://" + property.host + "/");
          if (parsed.hostname !== property.host && parsed.hostname !== "cloudtv.store") continue;
          candidate = "https://" + property.host + parsed.pathname + parsed.search;
        } catch (_) { continue; }
        if (!sitemapSet.has(candidate)) {
          const parsed = new URL(candidate);
          if (!parsed.pathname.toLowerCase().endsWith(".html")) {
            parsed.pathname += ".html";
            parsed.search = "";
          }
          candidate = parsed.origin + parsed.pathname + parsed.search;
        }
        if (sitemapSet.has(candidate)) seriesUrls.push(candidate);
      }
    } catch (error) {
      log("Series URL inspection sampling fallback for " + property.host + ": " + error.message);
    }
    const batch = [
      ...pickRotating(seriesUrls, 2, 2),
      ...pickRotating(movieUrls, 1, 2),
      ...pickRotating(channelUrls, 1, 1)
    ];
    if (batch.length < 5) {
      const staticUrls = urls.filter(url => !/\/movies\.html\?title=|\/tv\.html\?channel=/i.test(url));
      batch.push(...pickRotating(staticUrls.filter(url => !batch.includes(url)), 5 - batch.length, 5));
    }
    const uniqueBatch = [...new Set(batch)].slice(0, 5);
    log("Inspection sample " + property.host + ": " +
      Math.min(2, seriesUrls.length) + " series pool, " +
      Math.min(1, movieUrls.length) + " movie landing-page pool, " +
      "0 channel-player URLs (player routes are intentionally excluded).");
    let inspected = 0;
    for (const inspectionUrl of uniqueBatch) {
      let result = null, errorText = null;
      for (let attempt = 1; attempt <= 4; attempt++) {
        try {
          result = await googleRequest("https://searchconsole.googleapis.com/v1/urlInspection/index:inspect", token, {
            method: "POST",
            headers: { "content-type": "application/json" },
            body: JSON.stringify({ inspectionUrl, siteUrl: property.siteUrl, languageCode: "en-US" })
          });
          break;
        } catch (error) {
          errorText = error.message;
          if (attempt === 4 || !/429|500|502|503|504/.test(errorText)) break;
          await delay(attempt * 1500);
        }
      }
      const index = result && result.inspectionResult && result.inspectionResult.indexStatusResult || {};
      output.push({
        host: property.host, url: inspectionUrl,
        verdict: index.verdict || "INSPECTION_ERROR",
        coverageState: index.coverageState || "",
        robotsTxtState: index.robotsTxtState || "",
        indexingState: index.indexingState || "",
        pageFetchState: index.pageFetchState || "",
        lastCrawlTime: index.lastCrawlTime || "",
        googleCanonical: index.googleCanonical || "",
        userCanonical: index.userCanonical || "",
        error: errorText || ""
      });
      inspected++;
      await delay(110);
    }
    log("URL inspection " + property.host + ": checked " + inspected + " of " + urls.length +
      " sitemap URLs in this run (5-URL rotating batch).");
  }
  const reportPath = path.join(OUTPUT, "url-inspection-report.json");
  fs.writeFileSync(reportPath, JSON.stringify({
    generatedAt: new Date().toISOString(),
    note: "Rotating sample of up to 5 URLs per property per run; inspection reports current Google-known status and does not request indexing. The rotating sample covers the sitemap over successive runs.",
    results: output
  }, null, 2) + "\n", "utf8");
  const summary = {};
  for (const item of output) {
    const key = item.host + " | " + item.verdict;
    summary[key] = (summary[key] || 0) + 1;
  }
  for (const [key, count] of Object.entries(summary)) log("Index status " + key + ": " + count);
}

async function main() {
  const mode = process.argv[2] || "generate";
  if (mode === "generate") {
    buildSitemaps();
  } else if (mode === "submit") {
    await submitAndReport();
  } else if (mode === "inspect") {
    const token = await getAccessToken();
    await inspectSubmittedUrls(token);
  } else {
    throw new Error("Unknown mode: " + mode + ". Use generate, submit, or inspect.");
  }
}
main().catch(error => {
  process.stderr.write("[Cloud TV SEO] ERROR: " + error.stack + "\n");
  process.exitCode = 1;
});
