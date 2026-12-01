#!/usr/bin/env node
"use strict";

/*
 * Cloud TV IndexNow publisher.
 * Reads the four independently generated sitemaps and notifies IndexNow
 * separately for each hostname. It never edits HTML or canonical metadata.
 */
const fs = require("node:fs");
const path = require("node:path");

const ROOT = path.resolve(__dirname, "..");
const OUTPUT = path.join(ROOT, ".seo-generated");
const KEY_FILE = path.join(ROOT, "cloudtv-indexnow-key.txt");
const KEY_NAME = "cloudtv-indexnow-key.txt";
const SITEMAPS = [
  { host: "cloudtv.store", file: "sitemap-cloudtv-store.xml" },
  { host: "cloudtv.site.je", file: "sitemap-cloudtv-site-je.xml" },
  { host: "cloudtv.free.je", file: "sitemap-cloudtv-free-je.xml" },
  { host: "ultron3000.infinityfree.me", file: "sitemap-ultron3000-infinityfree-me.xml" }
];

function log(message) {
  process.stdout.write("[Cloud TV IndexNow] " + message + "\n");
}
function readUrls(file) {
  const xml = fs.readFileSync(file, "utf8");
  return [...xml.matchAll(new RegExp("<loc>([^<]+)</loc>", "g"))].map(match =>
    match[1].replace(/&amp;/g, "&").replace(/&lt;/g, "<")
      .replace(/&gt;/g, ">").replace(/&quot;/g, '"').replace(/&apos;/g, "'")
  );
}
async function submit(property, key, urls) {
  const endpoint = "https://api.indexnow.org/IndexNow";
  const keyUrl = "https://" + property.host + "/" + KEY_NAME;
  const keyResponse = await fetch(keyUrl, { redirect: "follow" });
  const hostedKey = (await keyResponse.text()).trim();
  if (!keyResponse.ok || hostedKey !== key) {
    throw new Error(property.host + " key verification file is not publicly available or does not match (HTTP " + keyResponse.status + ").");
  }
  const payload = {
    host: property.host,
    key,
    keyLocation: keyUrl,
    urlList: urls
  };
  const response = await fetch(endpoint, {
    method: "POST",
    headers: { "content-type": "application/json; charset=utf-8" },
    body: JSON.stringify(payload)
  });
  const body = await response.text();
  if (response.status !== 200 && response.status !== 202) {
    throw new Error(property.host + " IndexNow HTTP " + response.status + ": " + body.slice(0, 500));
  }
  log(property.host + ": accepted " + urls.length + " URLs (HTTP " + response.status + ")");
}
async function main() {
  const key = fs.readFileSync(KEY_FILE, "utf8").trim();
  if (!/^[a-f0-9]{8,128}$/i.test(key)) throw new Error("IndexNow key file is missing or invalid.");
  const failures = [];
  for (const property of SITEMAPS) {
    try {
      const sitemap = path.join(OUTPUT, property.file);
      if (!fs.existsSync(sitemap)) throw new Error("Missing generated sitemap: " + property.file);
      const urls = [...new Set(readUrls(sitemap))];
      if (!urls.length) throw new Error("Refusing to submit an empty URL list for " + property.host);
      if (urls.some(url => new URL(url).hostname !== property.host)) {
        throw new Error("Sitemap contains a URL outside the independent host " + property.host);
      }
      for (let offset = 0; offset < urls.length; offset += 10000) {
        await submit(property, key, urls.slice(offset, offset + 10000));
      }
    } catch (error) {
      failures.push(property.host + ": " + error.message);
      log("FAILED " + property.host + ": " + error.message);
    }
  }
  if (failures.length) {
    throw new Error("IndexNow submissions failed for: " + failures.join(" | "));
  }
}
main().catch(error => {
  process.stderr.write("[Cloud TV IndexNow] ERROR: " + error.stack + "\n");
  process.exitCode = 1;
});
