#!/usr/bin/env node
"use strict";
const fs = require("node:fs");
const path = require("node:path");
const { execFileSync } = require("node:child_process");
const ROOT = path.resolve(__dirname, "..");
const OUT = path.join(ROOT, ".seo-generated");
const EXCLUDED = new Set(["search.html", "search1.html", "test.html", "tv.html", "upload.html"]);

function trackedHtml() {
  return execFileSync("git", ["ls-files", "-z", "--", "*.html"], { cwd: ROOT, encoding: "utf8" })
    .split("\0").filter(Boolean).map(p => p.replace(/\\/g, "/"))
    .filter(p => !p.startsWith(".") && !EXCLUDED.has(path.posix.basename(p).toLowerCase()))
    .filter(p => fs.existsSync(path.join(ROOT, p)));
}
function attr(tag, name) {
  const m = tag.match(new RegExp("\\b" + name + "\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))", "i"));
  return m ? (m[1] || m[2] || m[3] || "").trim() : "";
}
function decode(s) {
  return String(s || "").replace(/&amp;/gi, "&").replace(/&quot;/gi, '"')
    .replace(/&#39;|&apos;/gi, "'").replace(/&lt;/gi, "<").replace(/&gt;/gi, ">");
}
function meta(html, key, value) {
  const tags = html.match(/<meta\b[^>]*>/gi) || [];
  for (const tag of tags) if (decode(attr(tag, key)).toLowerCase() === value.toLowerCase())
    return decode(attr(tag, "content"));
  return "";
}
function count(html, regex) { return (html.match(regex) || []).length; }

function main() {
  const pages = trackedHtml(), results = [], titleMap = new Map(), descriptionMap = new Map();
  for (const file of pages) {
    const html = fs.readFileSync(path.join(ROOT, file), "utf8");
    const title = decode((html.match(/<title\b[^>]*>([\s\S]*?)<\/title>/i) || [,""])[1]
      .replace(/<[^>]+>/g, "").replace(/\s+/g, " ").trim());
    const description = meta(html, "name", "description");
    const canonicalTag = (html.match(/<link\b[^>]*\brel\s*=\s*["']canonical["'][^>]*>/i) || [])[0] || "";
    const canonical = decode(attr(canonicalTag, "href"));
    const robots = meta(html, "name", "robots").toLowerCase();
    const h1 = count(html, /<h1\b/gi), images = html.match(/<img\b[^>]*>/gi) || [];
    const missingAlt = images.filter(tag => !attr(tag, "alt")).length;
    const internalLinks = (html.match(/<a\b[^>]*\bhref\s*=\s*["'](?!https?:|mailto:|tel:|#|javascript:)[^"']+["']/gi) || []).length;
    const jsonLd = /<script\b[^>]*type\s*=\s*["']application\/ld\+json["']/i.test(html);
    const issues = [];
    if (!title) issues.push("missing_title"); else if (title.length < 20 || title.length > 65) issues.push("title_length");
    if (!description) issues.push("missing_meta_description"); else if (description.length < 70 || description.length > 170) issues.push("description_length");
    if (!h1) issues.push("missing_h1"); if (h1 > 1) issues.push("multiple_h1");
    if (!canonical) issues.push("missing_canonical");
    if (!meta(html, "property", "og:title")) issues.push("missing_og_title");
    if (!meta(html, "property", "og:description")) issues.push("missing_og_description");
    if (!meta(html, "property", "og:image")) issues.push("missing_og_image");
    if (missingAlt) issues.push("images_missing_alt");
    if (!jsonLd) issues.push("no_json_ld");
    if (robots.includes("noindex")) issues.push("noindex");
    if (!/<html\b[^>]*\blang\s*=/i.test(html)) issues.push("missing_html_lang");
    if (!/<meta\b[^>]*name\s*=\s*["']viewport["']/i.test(html)) issues.push("missing_viewport");
    if (title) { const k = title.toLowerCase(); titleMap.set(k, [...(titleMap.get(k) || []), file]); }
    if (description) { const k = description.toLowerCase(); descriptionMap.set(k, [...(descriptionMap.get(k) || []), file]); }
    results.push({ file, title, titleLength: title.length, descriptionLength: description.length,
      canonical, h1Count: h1, imageCount: images.length, imagesMissingAlt: missingAlt,
      approximateInternalLinkCount: internalLinks, hasJsonLd: jsonLd, issues });
  }
  for (const row of results) {
    if (row.title && titleMap.get(row.title.toLowerCase()).length > 1) row.issues.push("duplicate_title");
    if (row.description && descriptionMap.get(row.description.toLowerCase()).length > 1) row.issues.push("duplicate_description");
  }
  fs.mkdirSync(OUT, { recursive: true });
  const report = { generatedAt: new Date().toISOString(),
    scope: "Tracked HTML pages; excludes search/player/test utility pages; audit is read-only.",
    pageCount: results.length, pagesWithIssues: results.filter(r => r.issues.length).length,
    issueCounts: {}, pages: results };
  for (const row of results) for (const issue of row.issues)
    report.issueCounts[issue] = (report.issueCounts[issue] || 0) + 1;
  fs.writeFileSync(path.join(OUT, "technical-seo-audit.json"), JSON.stringify(report, null, 2) + "\n");
  console.log("[Cloud TV SEO] Technical audit: " + report.pageCount + " pages; " +
    report.pagesWithIssues + " pages have at least one issue.");
  for (const [issue, n] of Object.entries(report.issueCounts).sort((a,b) => b[1]-a[1]))
    console.log("[Cloud TV SEO] " + issue + ": " + n);
}
main();
