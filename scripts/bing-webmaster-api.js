#!/usr/bin/env node
"use strict";

/*
 * Bing Webmaster JSON/REST integration for Cloud TV.
 * Uses one API key across verified properties, with an optional separate
 * key for cloudtv.store if that hostname belongs to another Bing account.
 */
const fs = require("node:fs");
const path = require("node:path");
const ROOT = path.resolve(__dirname, "..");
const OUT = path.join(ROOT, ".seo-generated");
const PROPERTIES = [
  { host: "cloudtv.store", sitemap: "https://cloudtv.store/sitemap-cloudtv-store.xml", file: "sitemap-cloudtv-store.xml" },
  { host: "cloudtv.site.je", sitemap: "https://cloudtv.site.je/sitemap-cloudtv-site-je.xml", file: "sitemap-cloudtv-site-je.xml" },
  { host: "cloudtv.free.je", sitemap: "https://cloudtv.free.je/sitemap-cloudtv-free-je.xml", file: "sitemap-cloudtv-free-je.xml" },
  { host: "ultron3000.infinityfree.me", sitemap: "https://ultron3000.infinityfree.me/sitemap-ultron3000-infinityfree-me.xml", file: "sitemap-ultron3000-infinityfree-me.xml" }
];
const BASE = "https://ssl.bing.com/webmaster/api.svc/json/";
function log(s) { process.stdout.write("[Bing Webmaster] " + s + "\n"); }
function unwrap(x) { return x && Object.prototype.hasOwnProperty.call(x, "d") ? x.d : x; }
function hostOf(value) {
  try { return new URL(value).hostname.toLowerCase(); } catch (_) { return ""; }
}
async function api(key, method, params, body) {
  const url = new URL(BASE + method);
  url.searchParams.set("apikey", key);
  for (const [k, v] of Object.entries(params || {})) url.searchParams.set(k, v);
  const response = await fetch(url, {
    method: body ? "POST" : "GET",
    headers: body ? { "content-type": "application/json; charset=utf-8" } : {},
    body: body ? JSON.stringify(body) : undefined
  });
  const raw = await response.text();
  let parsed = {};
  try { parsed = raw ? JSON.parse(raw) : {}; } catch (_) { parsed = { raw: raw }; }
  if (!response.ok) {
    const message = parsed && parsed.Message ? parsed.Message : raw.slice(0, 700);
    throw new Error(method + " HTTP " + response.status + ": " + message);
  }
  return unwrap(parsed);
}
async function main() {
  fs.mkdirSync(OUT, { recursive: true });
  const defaultKey = (process.env.BING_WEBMASTER_API_KEY || "").trim();
  const primaryKey = (process.env.BING_WEBMASTER_API_KEY_CLOUDTV_STORE || defaultKey).trim();
  const report = { generatedAt: new Date().toISOString(), api: "Bing Webmaster JSON/REST", domains: [], setup: [] };
  if (!defaultKey && !primaryKey) {
    report.setup.push("BING_WEBMASTER_API_KEY is not configured. IndexNow can still notify Bing, but Bing property reports and sitemap API submissions are waiting for this secret.");
    fs.writeFileSync(path.join(OUT, "bing-webmaster-report.json"), JSON.stringify(report, null, 2) + "\n");
    log("API key not configured; saved setup note. IndexNow remains independent.");
    return;
  }
  const keys = new Map();
  if (defaultKey) keys.set(defaultKey, null);
  if (primaryKey) keys.set(primaryKey, null);
  for (const key of keys.keys()) {
    try {
      const sites = await api(key, "GetUserSites");
      keys.set(key, Array.isArray(sites) ? sites : []);
      log("Retrieved " + (Array.isArray(sites) ? sites.length : 0) + " Bing Webmaster properties for an API account.");
    } catch (error) {
      report.setup.push("Could not read properties for one configured API key: " + error.message);
      keys.set(key, []);
    }
  }
  for (const property of PROPERTIES) {
    const key = property.host === "cloudtv.store" ? primaryKey : defaultKey;
    const row = { host: property.host, sitemap: property.sitemap, sitemapSubmitted: false, propertyFound: false };
    if (!key) {
      row.status = "Waiting for the relevant Bing API key.";
      report.domains.push(row);
      continue;
    }
    const sites = keys.get(key) || [];
    let site = sites.find(item => hostOf(item.Url || item.url || "") === property.host);
    if (!site) {
      const requestedSiteUrl = "https://" + property.host + "/";
      try {
        await api(key, "AddSite", {}, { siteUrl: requestedSiteUrl });
        row.propertyAdded = true;
        const refreshed = await api(key, "GetUserSites");
        site = (Array.isArray(refreshed) ? refreshed : []).find(item =>
          hostOf(item.Url || item.url || "") === property.host
        );
      } catch (error) {
        row.addSiteError = error.message;
      }
    }
    if (!site) {
      row.status = "Could not add or locate this hostname in the configured Bing account. It may belong to a different Bing account.";
      report.domains.push(row);
      log(property.host + ": add/list failed; no cross-account action taken.");
      continue;
    }
    const siteUrl = site.Url || site.url;
    row.propertyFound = true;
    row.siteUrl = siteUrl;
    row.isVerified = site.IsVerified === true || site.IsVerified === "true" || site.IsVerified === 1;
    if (site.AuthenticationCode) row.htmlVerificationCode = site.AuthenticationCode;
    if (site.DnsVerificationCode) row.dnsVerificationCode = site.DnsVerificationCode;
    if (!row.isVerified) {
      if (site.AuthenticationCode) {
        const verifyDir = path.join(OUT, "bing-verification", property.host);
        fs.mkdirSync(verifyDir, { recursive: true });
        const xml = '<?xml version="1.0"?>\\n<users>\\n<user>' + String(site.AuthenticationCode).trim() + '</user>\\n</users>\\n';
        fs.writeFileSync(path.join(verifyDir, "BingSiteAuth.xml"), xml);
        row.verificationFilePrepared = true;
        row.status = "Bing ownership verification file prepared for upload; awaiting Bing recheck.";
      } else {
        row.status = "Property is not verified and Bing did not return an XML verification code.";
      }
      report.domains.push(row);
      log(property.host + ": verification file prepared where an API code was available.");
      continue;
    }
    // Read the existing feed list first. Avoid repeatedly submitting a sitemap
    // that Bing already knows about; capture its current processing metadata.
    try {
      const feeds = await api(key, "GetFeeds", { siteUrl: siteUrl });
      row.feeds = feeds;
      const feedText = JSON.stringify(feeds || []).toLowerCase();
      row.sitemapAlreadyRegistered = feedText.includes(property.sitemap.toLowerCase());
    } catch (error) {
      row.feedsError = error.message;
      row.sitemapAlreadyRegistered = false;
    }
    if (row.sitemapAlreadyRegistered) {
      row.sitemapSubmitted = true;
      row.status = "Sitemap is already registered in Bing; latest feed details are included for processing monitoring.";
      log(property.host + ": sitemap already registered; checked existing feed status.");
    } else {
      try {
        await api(key, "SubmitFeed", {}, { siteUrl: siteUrl, feedUrl: property.sitemap });
        row.sitemapSubmitted = true;
        row.status = "Bing accepted the sitemap submission request.";
        log(property.host + ": sitemap submitted.");
      } catch (error) {
        row.submitError = error.message;
        row.status = "Property verified, but sitemap submission failed.";
        log(property.host + ": sitemap submission failed: " + error.message);
      }
    }
    const stats = [
      ["GetRankAndTrafficStats", "traffic"],
      ["GetCrawlStats", "crawl"],
      ["GetQueryStats", "queries"]
    ];
    for (const [method, field] of stats) {
      try {
        row[field] = await api(key, method, { siteUrl: siteUrl });
      } catch (error) {
        row[field + "Error"] = error.message;
      }
    }
    report.domains.push(row);
  }
  fs.writeFileSync(path.join(OUT, "bing-webmaster-report.json"), JSON.stringify(report, null, 2) + "\n");
  for (const row of report.domains) log(row.host + ": " + row.status);
}
main().catch(error => {
  process.stderr.write("[Bing Webmaster] ERROR: " + error.stack + "\n");
  process.exitCode = 1;
});
