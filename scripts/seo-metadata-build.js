#!/usr/bin/env node
"use strict";

/*
 * Cloud TV host-aware SEO metadata builder.
 * Generates self-referencing canonicals for the exact deployment hostname,
 * page-specific Open Graph/Twitter metadata, and conservative WebPage JSON-LD.
 * It never changes page layout, player code, ads, scripts, or visible content.
 */
const fs = require("node:fs");
const path = require("node:path");
const { execFileSync } = require("node:child_process");

const ROOT = path.resolve(__dirname, "..");
const EXCLUDED = new Set(["search.html", "search1.html", "test.html", "tv.html", "upload.html"]);
const DEFAULT_IMAGE = "https://static.readdy.ai/image/0ece273271e400e488b9947cb1e99e9a/a79b6f32c71c4ee2094ead0eb9c84c9b.png";

function attr(tag, name) {
  const m = tag.match(new RegExp("\\b" + name + "\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))", "i"));
  return m ? (m[1] || m[2] || m[3] || "").trim() : "";
}
function decode(s) {
  let value = String(s || "");
  for (let i = 0; i < 8; i++) {
    const next = value.replace(/&amp;/gi, "&").replace(/&quot;/gi, '"')
      .replace(/&#39;|&apos;/gi, "'").replace(/&lt;/gi, "<").replace(/&gt;/gi, ">")
      .replace(/&#(\d+);/g, (_, n) => String.fromCodePoint(Number(n)));
    if (next === value) break;
    value = next;
  }
  return value;
}
function cleanText(s) {
  return decode(String(s || "").replace(/<script\b[\s\S]*?<\/script>/gi, " ")
    .replace(/<style\b[\s\S]*?<\/style>/gi, " ").replace(/<[^>]+>/g, " ")
    .replace(/&nbsp;/gi, " ").replace(/\s+/g, " ")).trim();
}
function escAttr(s) {
  return String(s).replace(/&/g, "&amp;").replace(/"/g, "&quot;")
    .replace(/</g, "&lt;").replace(/>/g, "&gt;");
}
function trackedHtml() {
  return execFileSync("git", ["ls-files", "-z", "--", "*.html"], {
    cwd: ROOT, encoding: "utf8"
  }).split("\0").filter(Boolean).map(p => p.replace(/\\/g, "/"))
    .filter(p => !p.startsWith(".") && !EXCLUDED.has(path.posix.basename(p).toLowerCase()))
    .filter(p => fs.existsSync(path.join(ROOT, p)));
}
function pageLabel(file) {
  if (file.toLowerCase() === "index.html") return "Cloud TV — Curated World";
  return path.posix.basename(file, ".html").replace(/[-_]+/g, " ")
    .replace(/\b\w/g, c => c.toUpperCase());
}
function pageUrl(host, file) {
  const suffix = file.toLowerCase() === "index.html" ? "/" :
    "/" + file.split("/").map(encodeURIComponent).join("/");
  return "https://" + host + suffix;
}
function setMeta(html, keyName, keyValue, content) {
  const tags = html.match(/<meta\b[^>]*>/gi) || [];
  for (const tag of tags) {
    if (attr(tag, keyName).toLowerCase() !== keyValue.toLowerCase()) continue;
    const replacement = /\bcontent\s*=\s*(?:"[^"]*"|'[^']*'|[^\s>]+)/i;
    const updated = replacement.test(tag)
      ? tag.replace(replacement, 'content="' + escAttr(content) + '"')
      : tag.replace(/\/?>$/, ' content="' + escAttr(content) + '">');
    return html.replace(tag, updated);
  }
  return html.replace(/<\/head\s*>/i,
    '<meta ' + keyName + '="' + escAttr(keyValue) + '" content="' + escAttr(content) + '">\n</head>');
}
function setCanonical(html, url) {
  const tags = html.match(/<link\b[^>]*>/gi) || [];
  for (const tag of tags) {
    const rel = attr(tag, "rel").toLowerCase().split(/\s+/);
    if (!rel.includes("canonical")) continue;
    const replacement = /\bhref\s*=\s*(?:"[^"]*"|'[^']*'|[^\s>]+)/i;
    const updated = replacement.test(tag)
      ? tag.replace(replacement, 'href="' + escAttr(url) + '"')
      : tag.replace(/\/?>$/, ' href="' + escAttr(url) + '">');
    return html.replace(tag, updated);
  }
  return html.replace(/<\/head\s*>/i,
    '<link rel="canonical" href="' + escAttr(url) + '">\n</head>');
}
function extractImage(html) {
  const existing = (html.match(/<meta\b[^>]*>/gi) || [])
    .find(tag => attr(tag, "property").toLowerCase() === "og:image");
  if (existing && /^https?:\/\//i.test(decode(attr(existing, "content")))) return decode(attr(existing, "content"));

  const candidates = [];
  for (const m of html.matchAll(/<img\b[^>]*>/gi)) {
    const tag = m[0], src = decode(attr(tag, "src"));
    if (/^https?:\/\//i.test(src) && !/\$\{|<|>/i.test(src)) {
      candidates.push({ url: src, hint: attr(tag, "alt") + " " + attr(tag, "class") });
    }
  }
  for (const m of html.matchAll(/https?:\/\/[^\s"'<>\\)]+/gi)) {
    const url = m[0].replace(/[),.;]+$/, "");
    if (/(image\.tmdb\.org\/t\/p\/|\.jpe?g(?:\?|$)|\.png(?:\?|$)|\.webp(?:\?|$)|\.avif(?:\?|$))/i.test(url)) {
      candidates.push({ url, hint: "" });
    }
  }
  const usable = candidates.filter(item =>
    !/logo|favicon|icon|avatar|placeholder/i.test(item.hint + " " + item.url));
  const preferred = usable.find(item => /image\.tmdb\.org\/t\/p\//i.test(item.url)) || usable[0];
  return preferred ? preferred.url : DEFAULT_IMAGE;
}
function getTitle(html, file) {
  const raw = (html.match(/<title\b[^>]*>([\s\S]*?)<\/title>/i) || [,""])[1];
  let title = cleanText(raw);
  if (!title || /^cloud\s*tv$/i.test(title)) {
    const h1 = (html.match(/<h1\b[^>]*>([\s\S]*?)<\/h1>/i) || [,""])[1];
    const heading = cleanText(h1);
    title = heading && !/^cloud\s*tv$/i.test(heading) ? heading : pageLabel(file);
  }
  if (title.length < 20 && !/cloud\s*tv/i.test(title)) title += " | Cloud TV";
  return title;
}
function getDescription(html, title) {
  const tags = html.match(/<meta\b[^>]*>/gi) || [];
  const existing = tags.find(tag =>
    attr(tag, "name").toLowerCase() === "description");
  let description = existing ? decode(attr(existing, "content")) : "";
  const generic = /^Explore .+ on Cloud TV\. Browse curated movie and television collections, discover titles, and view related entertainment information\.$/i.test(description);
  if (!description || description.length < 70 || generic) {
    const topic = title.replace(/\s*\|\s*Cloud TV$/i, "").replace(/\s*—\s*Cloud TV$/i, "").trim();
    description = "Browse " + topic + " on Cloud TV. Discover related movies, television series and curated entertainment collections in one place.";
  } else if (description.length > 170) {
    description = description.slice(0, 167).replace(/\s+\S*$/, "") + "...";
  }
  return description;
}
function main() {
  const host = (process.argv[2] || "").trim().toLowerCase();
  if (!/^(cloudtv\.store|cloudtv\.site\.je|cloudtv\.free\.je|ultron3000\.infinityfree\.me)$/.test(host)) {
    throw new Error("Pass one approved deployment hostname: cloudtv.store, cloudtv.site.je, cloudtv.free.je, or ultron3000.infinityfree.me");
  }
  const files = trackedHtml();
  let changed = 0;
  for (const file of files) {
    const full = path.join(ROOT, file);
    let html = fs.readFileSync(full, "utf8");
    const before = html;
    const canonical = pageUrl(host, file);
    const title = getTitle(html, file);
    const description = getDescription(html, title);
    const image = extractImage(html);
    const langMatch = html.match(/<html\b[^>]*\blang\s*=\s*["']([^"']+)["']/i);
    const lang = langMatch ? langMatch[1] : (/marathi/i.test(file) ? "mr" : (/hindi/i.test(file) ? "hi" : "en"));

    if (!/<html\b[^>]*\blang\s*=/i.test(html)) {
      html = html.replace(/<html\b/i, '<html lang="' + lang + '"');
    }
    if (!/<meta\b[^>]*\bname\s*=\s*["']viewport["']/i.test(html)) {
      html = html.replace(/<\/head\s*>/i, '<meta name="viewport" content="width=device-width, initial-scale=1">\n</head>');
    }
    const titleTag = html.match(/<title\b[^>]*>[\s\S]*?<\/title>/i);
    if (titleTag) html = html.replace(titleTag[0], "<title>" + escAttr(title).replace(/&quot;/g, '"') + "</title>");
    else html = html.replace(/<\/head\s*>/i, "<title>" + escAttr(title) + "</title>\n</head>");

    const descTag = (html.match(/<meta\b[^>]*>/gi) || []).find(tag => attr(tag, "name").toLowerCase() === "description");
    if (descTag) html = setMeta(html, "name", "description", description);
    else html = setMeta(html, "name", "description", description);

    html = setCanonical(html, canonical);
    html = setMeta(html, "property", "og:title", title);
    html = setMeta(html, "property", "og:description", description);
    html = setMeta(html, "property", "og:type", "website");
    html = setMeta(html, "property", "og:url", canonical);
    html = setMeta(html, "property", "og:site_name", "Cloud TV");
    html = setMeta(html, "property", "og:image", image);
    html = setMeta(html, "property", "og:image:alt", title + " — Cloud TV");
    html = setMeta(html, "name", "twitter:card", "summary_large_image");
    html = setMeta(html, "name", "twitter:title", title);
    html = setMeta(html, "name", "twitter:description", description);
    html = setMeta(html, "name", "twitter:image", image);

    if (!/<script\b[^>]*type\s*=\s*["']application\/ld\+json["']/i.test(html)) {
      const schema = {
        "@context": "https://schema.org",
        "@type": "WebPage",
        "name": title,
        "description": description,
        "url": canonical,
        "inLanguage": lang,
        "isPartOf": { "@type": "WebSite", "name": "Cloud TV", "url": "https://" + host + "/" },
        "primaryImageOfPage": { "@type": "ImageObject", "contentUrl": image }
      };
      html = html.replace(/<\/head\s*>/i,
        '<script type="application/ld+json">' + JSON.stringify(schema) + '</script>\n</head>');
    }
    if (html !== before) {
      fs.writeFileSync(full, html, "utf8");
      changed++;
    }
  }
  process.stdout.write("[Cloud TV SEO] " + host + ": metadata prepared for " + files.length +
    " pages; updated " + changed + " files. Canonicals remain self-referencing per domain.\n");
}
main();
