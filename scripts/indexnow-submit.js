#!/usr/bin/env node
"use strict";

/*
 * Cloud TV IndexNow change notifier.
 * Sends only indexable HTML URLs changed in the deployment commit.
 * Added, modified, renamed and deleted URLs are reported per independent host.
 * No HTML, canonical tags, redirects or player code are modified.
 */
const fs = require("node:fs");
const path = require("node:path");
const { execFileSync } = require("node:child_process");

const ROOT = path.resolve(__dirname, "..");
const OUTPUT = path.join(ROOT, ".seo-generated");
const KEY_FILE = path.join(ROOT, "cloudtv-indexnow-key.txt");
const KEY_NAME = "cloudtv-indexnow-key.txt";
const BOOTSTRAP_MARKER = path.join(ROOT, ".indexnow-bootstrap");
const COMMIT = (process.env.INDEXNOW_COMMIT || process.env.GITHUB_SHA || "").trim();
const PROPERTIES = [
  "cloudtv.store",
  "cloudtv.site.je",
  "cloudtv.free.je",
  "ultron3000.infinityfree.me"
];
const EXCLUDED = new Set(["search.html", "search1.html", "test.html", "tv.html", "upload.html"]);

function log(message) {
  process.stdout.write("[Cloud TV IndexNow] " + message + "\n");
}
function git(args, allowFailure = false) {
  try {
    return execFileSync("git", args, { cwd: ROOT, encoding: "utf8", maxBuffer: 20 * 1024 * 1024 });
  } catch (error) {
    if (allowFailure) return "";
    throw error;
  }
}
function changedHtmlFiles(commit) {
  if (!commit) throw new Error("Missing INDEXNOW_COMMIT; cannot safely identify changed pages.");
  const parent = git(["rev-parse", commit + "^"], true).trim();
  if (!parent) {
    log("No parent commit found; first commit has no comparable HTML changes.");
    return [];
  }
  const raw = git(["diff", "--name-status", "-M", "-z", parent, commit, "--", "*.html"]);
  const fields = raw.split("\0").filter(Boolean);
  const changes = [];
  for (let i = 0; i < fields.length;) {
    const status = fields[i++];
    if (status.startsWith("R") || status.startsWith("C")) {
      const oldPath = fields[i++];
      const newPath = fields[i++];
      changes.push({ status: "D", file: oldPath });
      changes.push({ status: "A", file: newPath });
    } else {
      changes.push({ status: status[0], file: fields[i++] });
    }
  }
  return changes.filter(item => item.file && item.file.toLowerCase().endsWith(".html"));
}
function htmlAt(commit, file) {
  try {
    return git(["show", commit + ":" + file]);
  } catch (_) {
    return "";
  }
}
function isIndexableHtml(commit, file) {
  if (EXCLUDED.has(path.posix.basename(file).toLowerCase())) return false;
  const html = htmlAt(commit, file);
  if (!html) return false;
  return !/<meta\b[^>]*(?:name|property)\s*=\s*["']robots["'][^>]*content\s*=\s*["'][^"']*noindex/i.test(html) &&
    !/<meta\b[^>]*content\s*=\s*["'][^"']*noindex[^"']*["'][^>]*(?:name|property)\s*=\s*["']robots["']/i.test(html);
}
function pageUrl(host, file) {
  if (file === "index.html") return "https://" + host + "/";
  return "https://" + host + "/" + file.split("/").map(encodeURIComponent).join("/");
}
function readSitemapUrls(file) {
  const xml = fs.readFileSync(file, "utf8");
  return [...xml.matchAll(/<loc>([\s\S]*?)<\/loc>/gi)].map(match =>
    match[1].trim().replace(/&amp;/g, "&").replace(/&lt;/g, "<").replace(/&gt;/g, ">").replace(/&quot;/g, '"').replace(/&apos;/g, "'")
  ).filter(Boolean);
}
function collectBootstrapUrls() {
  const sitemapFiles = {
    "cloudtv.store": "sitemap-cloudtv-store.xml",
    "cloudtv.site.je": "sitemap-cloudtv-site-je.xml",
    "cloudtv.free.je": "sitemap-cloudtv-free-je.xml",
    "ultron3000.infinityfree.me": "sitemap-ultron3000-infinityfree-me.xml"
  };
  const urlsByHost = {};
  for (const [host, file] of Object.entries(sitemapFiles)) {
    const urls = [...new Set(readSitemapUrls(path.join(OUTPUT, file)))];
    if (!urls.length) throw new Error("Bootstrap sitemap is empty for " + host + ".");
    if (urls.some(url => new URL(url).hostname !== host)) throw new Error("Bootstrap sitemap contains a URL for the wrong host: " + host);
    urlsByHost[host] = new Set(urls);
  }
  return urlsByHost;
}
function collectChangedUrls(commit) {
  const changes = changedHtmlFiles(commit);
  const urlsByHost = Object.fromEntries(PROPERTIES.map(host => [host, new Set()]));
  for (const change of changes) {
    const relevantCommit = change.status === "D" ? commit + "^" : commit;
    if (!isIndexableHtml(relevantCommit, change.file)) continue;
    for (const host of PROPERTIES) urlsByHost[host].add(pageUrl(host, change.file));
  }
  return { changes, urlsByHost };
}
async function fetchWithRetry(url, options = {}, attempts = 6) {
  let lastError;
  for (let attempt = 1; attempt <= attempts; attempt++) {
    try {
      const response = await fetch(url, { ...options, signal: AbortSignal.timeout(30000) });
      if (response.status >= 500 && attempt < attempts) {
        await response.arrayBuffer().catch(() => {});
        await new Promise(resolve => setTimeout(resolve, attempt * 2500));
        continue;
      }
      return response;
    } catch (error) {
      lastError = error;
      if (attempt < attempts) {
        log("Temporary connection failure for " + url + " (attempt " + attempt + "/" + attempts + "): " + error.message);
        await new Promise(resolve => setTimeout(resolve, attempt * 3000));
      }
    }
  }
  throw lastError || new Error("Request failed after retries: " + url);
}
async function submit(host, key, urls) {
  const keyUrl = "https://" + host + "/" + KEY_NAME;
  let keyResponse;
  try {
    keyResponse = await fetchWithRetry(keyUrl, { redirect: "follow" });
  } catch (error) {
    throw new Error("key file could not be fetched after retries at " + keyUrl + ": " + error.message);
  }
  const hostedKey = (await keyResponse.text()).trim();
  if (!keyResponse.ok || hostedKey !== key) {
    throw new Error("key file check failed at " + keyUrl + " (HTTP " + keyResponse.status + ").");
  }
  const response = await fetchWithRetry("https://api.indexnow.org/IndexNow", {
    method: "POST",
    headers: { "content-type": "application/json; charset=utf-8" },
    body: JSON.stringify({ host, key, keyLocation: keyUrl, urlList: urls })
  });
  const body = await response.text();
  if (response.status !== 200 && response.status !== 202) {
    throw new Error("IndexNow HTTP " + response.status + ": " + body.slice(0, 500));
  }
  return { httpStatus: response.status, submitted: urls.length, response: body.slice(0, 300) };
}
async function main() {
  fs.mkdirSync(OUTPUT, { recursive: true });
  const key = fs.readFileSync(KEY_FILE, "utf8").trim();
  if (!/^[a-z0-9-]{8,128}$/i.test(key)) throw new Error("IndexNow key is missing or invalid.");
  const bootstrap = fs.existsSync(BOOTSTRAP_MARKER);
  const collected = bootstrap ? { changes: [], urlsByHost: collectBootstrapUrls() } : collectChangedUrls(COMMIT);
  const { changes, urlsByHost } = collected;
  const report = {
    generatedAt: new Date().toISOString(),
    commit: COMMIT,
    mode: bootstrap ? "one-time-full-sitemap-bootstrap" : "changed-indexable-html-only",
    changedHtmlFiles: changes,
    domains: []
  };
  log(bootstrap
    ? "One-time bootstrap: submitting each independent domain's sitemap URLs."
    : "Deployment commit " + COMMIT + " contains " + changes.length + " changed HTML path events.");
  const failures = [];
  for (const host of PROPERTIES) {
    const urls = [...urlsByHost[host]];
    if (!urls.length) {
      report.domains.push({ host, submitted: 0, status: "No indexable HTML changes in this deployment." });
      log(host + ": no changed indexable HTML URLs; skipped.");
      continue;
    }
    try {
      const batches = [];
      for (let offset = 0; offset < urls.length; offset += 10000) {
        batches.push(await submit(host, key, urls.slice(offset, offset + 10000)));
      }
      report.domains.push({ host, urls, batches, submitted: urls.length, status: "Accepted by IndexNow; indexing is not guaranteed." });
      log(host + ": accepted " + urls.length + " changed URLs; HTTP " + batches.map(x => x.httpStatus).join(","));
    } catch (error) {
      failures.push(host + ": " + error.message);
      report.domains.push({ host, urls, submitted: 0, status: "FAILED", error: error.message });
      log(host + ": FAILED " + error.message);
    }
  }
  fs.writeFileSync(path.join(OUTPUT, "indexnow-report.json"), JSON.stringify(report, null, 2) + "\n");
  if (failures.length) throw new Error("IndexNow failed for: " + failures.join(" | "));
}
main().catch(error => {
  process.stderr.write("[Cloud TV IndexNow] ERROR: " + error.stack + "\n");
  process.exitCode = 1;
});
