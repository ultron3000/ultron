#!/usr/bin/env node
"use strict";

/*
 * Build a host-specific robots.txt and root sitemap alias.
 * The actual URL set comes from seo-autopilot.js and contains only tracked,
 * indexable HTML pages for the selected hostname.
 */
const fs = require("node:fs");
const path = require("node:path");

const ROOT = path.resolve(__dirname, "..");
const SITEMAPS = {
  "cloudtv.store": "sitemap-cloudtv-store.xml",
  "cloudtv.site.je": "sitemap-cloudtv-site-je.xml",
  "cloudtv.free.je": "sitemap-cloudtv-free-je.xml",
  "ultron3000.infinityfree.me": "sitemap-ultron3000-infinityfree-me.xml"
};

function main() {
  const host = String(process.argv[2] || "").trim().toLowerCase();
  const sitemapName = SITEMAPS[host];
  if (!sitemapName) throw new Error("Unsupported Cloud TV hostname: " + host);

  const generated = path.join(ROOT, ".seo-generated", sitemapName);
  if (!fs.existsSync(generated)) throw new Error("Generate the host sitemap first: " + generated);
  const xml = fs.readFileSync(generated, "utf8");
  if (!xml.includes("<urlset") || !xml.includes("https://" + host + "/")) {
    throw new Error("Sitemap validation failed for " + host);
  }

  fs.writeFileSync(path.join(ROOT, sitemapName), xml, "utf8");
  fs.writeFileSync(path.join(ROOT, "sitemap.xml"), xml, "utf8");
  const robots = [
    "User-agent: *",
    "Allow: /",
    "",
    "Sitemap: https://" + host + "/" + sitemapName,
    ""
  ].join("\n");
  fs.writeFileSync(path.join(ROOT, "robots.txt"), robots, "utf8");
  process.stdout.write("[Cloud TV SEO] " + host + ": robots.txt and both sitemap paths generated.\n");
}

main();
