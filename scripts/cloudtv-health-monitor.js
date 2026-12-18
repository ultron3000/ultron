const fs = require("node:fs");
const { execFileSync } = require("node:child_process");

const repo = "ultron3000/ultron";
const token = process.env.GITHUB_TOKEN || "";
const timeoutMs = 15000;

async function checkUrl(name, url) {
  const start = Date.now();
  try {
    const response = await fetch(url, { redirect: "follow", signal: AbortSignal.timeout(timeoutMs), headers: { "User-Agent": "CloudTV-Health-Monitor/1.0" } });
    return { name, url, status: response.ok ? "OK" : "Failed", httpStatus: response.status, durationMs: Date.now() - start };
  } catch (error) {
    return { name, url, status: "Failed", httpStatus: null, durationMs: Date.now() - start, error: String(error.message || error).slice(0, 160) };
  }
}

async function github(path) {
  const response = await fetch("https://api.github.com/" + path, {
    headers: { "Accept": "application/vnd.github+json", "X-GitHub-Api-Version": "2022-11-28", ...(token ? { Authorization: "Bearer " + token } : {}) },
    signal: AbortSignal.timeout(timeoutMs)
  });
  if (!response.ok) throw new Error("GitHub API HTTP " + response.status);
  return response.json();
}

async function workflow(file) {
  try {
    const data = await github("repos/" + repo + "/actions/workflows/" + file + "/runs?branch=main&per_page=1");
    const run = data.workflow_runs?.[0];
    if (!run) return { state: "Unknown", url: null, conclusion: null };
    return { state: run.status === "completed" ? (run.conclusion === "success" ? "Success" : "Failed") : "Running", url: run.html_url, conclusion: run.conclusion, updatedAt: run.updated_at };
  } catch (error) { return { state: "Unavailable", error: String(error.message || error).slice(0, 140) }; }
}

async function latestRelease() {
  try {
    const r = await github("repos/" + repo + "/releases/tags/cloudtv-android-latest");
    return { state: r.assets?.some(a => a.name.endsWith(".apk")) ? "Published" : "Missing APK asset", url: r.html_url, assets: (r.assets || []).map(a => a.name) };
  } catch (error) { return { state: "Unavailable", error: String(error.message || error).slice(0, 140) }; }
}

function readVersions() {
  const gradle = fs.readFileSync("android/app/build.gradle.kts", "utf8");
  const code = gradle.match(/versionCode\s*=\s*(\d+)/)?.[1] || null;
  const name = gradle.match(/versionName\s*=\s*"([^"]+)"/)?.[1] || null;
  const playCode = gradle.match(/output\.versionCode\.set\((\d+)\)/)?.[1] || null;
  const playName = gradle.match(/output\.versionName\.set\("([^"]+)"\)/)?.[1] || null;
  let manifest = {};
  try { manifest = JSON.parse(fs.readFileSync("android-update.json", "utf8")); } catch {}
  return {
    apk: { packageName: "store.cloudtv.android", version: manifest.versionName || name, versionCode: manifest.versionCode || Number(code), updateManifest: "https://cloudtv.store/android-update.json" },
    play: { packageName: "store.cloudtv.android.play", version: playName, versionCode: playCode, listingUrl: "https://play.google.com/store/apps/details?id=store.cloudtv.android.play" }
  };
}

async function main() {
  const hosts = ["cloudtv.store", "cloudtv.site.je", "cloudtv.free.je", "ultron3000.infinityfree.me"];
  const domains = await Promise.all(hosts.map(host => checkUrl(host, "https://" + host + "/")));
  const urls = [
    ["Cloud TV statistics Worker", "https://cloudtv-stats.jarfri3000.workers.dev/health"],
    ["APK update manifest", "https://cloudtv.store/android-update.json"],
    ["App catalogue", "https://raw.githubusercontent.com/" + repo + "/main/cloudtv-app-catalogue.json"],
    ["Live channel feed", "https://raw.githubusercontent.com/" + repo + "/main/channels2.json"],
    ["Google Play listing", "https://play.google.com/store/apps/details?id=store.cloudtv.android.play"]
  ];
  const endpointChecks = await Promise.all(urls.map(([name, url]) => checkUrl(name, url)));
  const versions = readVersions();
  let contentInventory = {};
  try {
    const catalogue = JSON.parse(fs.readFileSync("cloudtv-app-catalogue.json", "utf8"));
    const channels = JSON.parse(fs.readFileSync("channels2.json", "utf8"));
    const counts = catalogue.counts || {};
    const htmlPages = execFileSync("git", ["ls-files", "*.html"], { encoding: "utf8" }).trim().split(/\r?\n/).filter(Boolean);
    contentInventory = {
      generatedAt: catalogue.generatedAt || null,
      htmlPages: htmlPages.length,
      movies: Number(counts.movies || (catalogue.movies || []).length),
      series: Number(counts.series || (catalogue.series || []).length),
      channels: Array.isArray(channels) ? channels.length : Number(counts.channels || 0),
      animations: Number(counts.animations || 0),
      curatedWorlds: Number(counts.curatedWorlds || 0),
      sequels: Number(counts.sequels || 0),
      studioFranchises: Number(counts.studioFranchises || 0),
      collectionDetails: Number(counts.collectionDetails || 0)
    };
  } catch (error) {
    contentInventory = { error: String(error.message || error).slice(0, 140) };
  }
  const [apkWorkflow, playWorkflow, release] = await Promise.all([
    workflow("cloudtv-android-apk.yml"), workflow("cloudtv-android-aab.yml"), latestRelease()
  ]);
  const endpoint = name => endpointChecks.find(x => x.name === name);
  const worker = endpoint("Cloud TV statistics Worker");
  const manifestCheck = endpoint("APK update manifest");
  const catalogueCheck = endpoint("App catalogue");
  const channelsCheck = endpoint("Live channel feed");
  const playListingCheck = endpoint("Google Play listing");
  // Google Play may return 404 for a private, staged, or not-yet-public listing.
  // Treat that as unverified rather than declaring the app broken.
  const playListingStatus = playListingCheck?.httpStatus === 404
    ? "Unverified"
    : playListingCheck?.status === "OK" ? "OK" : "Failed";
  const checks = [
    ...domains.map(x => ({ name: "Network node", status: x.status })),
    { name: "Statistics and telemetry", status: worker?.status === "OK" ? "OK" : "Failed" },
    { name: "APK update manifest", status: manifestCheck?.status === "OK" ? "OK" : "Failed" },
    { name: "Catalogue feed", status: catalogueCheck?.status === "OK" ? "OK" : "Failed" },
    { name: "Live channel feed", status: channelsCheck?.status === "OK" ? "OK" : "Failed" },
    { name: "Google Play listing", status: playListingStatus },
    { name: "Direct experience", status: apkWorkflow.state === "Success" ? "OK" : apkWorkflow.state === "Running" ? "Pending" : "Failed" },
    { name: "Play experience", status: playWorkflow.state === "Success" ? "OK" : playWorkflow.state === "Running" ? "Pending" : "Failed" },
    { name: "Distribution availability", status: release.state === "Published" ? "OK" : "Failed" }
  ];
  const data = {
    schemaVersion: 1,
    checkedAt: new Date().toISOString(),
    monitorIntervalMinutes: 15,
    services: endpointChecks.map(x => ({
      name: x.name,
      status: x.name === "Google Play listing" ? playListingStatus : x.status,
      httpStatus: x.httpStatus,
      durationMs: x.durationMs
    })),
    domains: domains.map(x => ({ host: x.name, status: x.status, httpStatus: x.httpStatus, durationMs: x.durationMs })),
    apps: {
      apk: { version: versions.apk.version, workflow: apkWorkflow.state, release: release.state },
      play: { version: versions.play.version, workflow: playWorkflow.state, listing: playListingStatus }
    },
    checks
  };
  fs.writeFileSync("health-status.json", JSON.stringify(data, null, 2) + "\n");
  console.log(JSON.stringify({ checkedAt: data.checkedAt, checks: data.checks }, null, 2));
}
main().catch(error => { console.error(error); process.exit(1); });