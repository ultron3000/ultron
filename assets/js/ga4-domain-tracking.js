(function () {
  "use strict";

  // Each hostname reports to its own GA4 property.
  var host = window.location.hostname.toLowerCase();
  if (host.indexOf("www.") === 0) host = host.slice(4);
  var measurementIds = {
    "cloudtv.store": "G-CC6LCH1EJH",
    "cloudtv.site.je": "G-X9YEPH7LB6",
    "cloudtv.free.je": "G-C5NNR4HDBF",
    "ultron3000.infinityfree.me": "G-27RVPY6G4E"
  };
  var measurementId = measurementIds[host];

  // Unknown hosts are deliberately not tracked.
  if (!measurementId || window.__cloudTvGa4Loaded) return;
  window.__cloudTvGa4Loaded = true;

  window.dataLayer = window.dataLayer || [];
  window.gtag = window.gtag || function () {
    window.dataLayer.push(arguments);
  };

  window.gtag("js", new Date());
  window.gtag("config", measurementId);

  var tag = document.createElement("script");
  tag.async = true;
  tag.src = "https://www.googletagmanager.com/gtag/js?id=" +
    encodeURIComponent(measurementId);
  document.head.appendChild(tag);

  // First-party, privacy-minimised live website presence. Session ID exists only
  // in sessionStorage and is hashed by the Worker before it is stored.
  var webSessionId = "";
  try {
    webSessionId = sessionStorage.getItem("ctv_web_session") || "";
    if (!/^[A-Za-z0-9_-]{24,80}$/.test(webSessionId)) {
      var bytes = new Uint8Array(24);
      crypto.getRandomValues(bytes);
      webSessionId = Array.from(bytes, function (b) { return b.toString(16).padStart(2, "0"); }).join("");
      sessionStorage.setItem("ctv_web_session", webSessionId);
    }
  } catch (ignore) {
    webSessionId = Array.from(crypto.getRandomValues(new Uint8Array(24)), function (b) { return b.toString(16).padStart(2, "0"); }).join("");
  }
  var workerBase = "https://cloudtv-stats.jarfri3000.workers.dev";
  var referrerHost = "", sourceType = "direct";
  try {
    referrerHost = document.referrer ? new URL(document.referrer).hostname.toLowerCase().replace(/^www\\./, "").slice(0, 120) : "";
    if (referrerHost) {
      if (referrerHost === host || /(^|\\.)cloudtv\\.(store|site\\.je|free\\.je)$/.test(referrerHost) || referrerHost === "ultron3000.infinityfree.me") sourceType = "internal";
      else if (/(google|bing|yahoo|duckduckgo|baidu|yandex)\\./i.test(referrerHost)) sourceType = "search";
      else if (/(facebook|instagram|tiktok|youtube|youtu\\.be|x\\.com|twitter|reddit|pinterest|linkedin)\\./i.test(referrerHost)) sourceType = "social";
      else sourceType = "referral";
    }
  } catch (ignore) {}
  function webPayload(eventType, label) {
    return {
      sessionId: webSessionId,
      domain: host,
      pagePath: window.location.pathname,
      pageTitle: document.title.slice(0, 120),
      eventType: eventType,
      eventLabel: String(label || "").replace(/[<>]/g, "").slice(0, 100),
      sourceType: sourceType,
      referrerHost: referrerHost
    };
  }
  function postWeb(path, payload) {
    try {
      fetch(workerBase + path, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(payload),
        keepalive: true,
        mode: "cors"
      }).catch(function () {});
    } catch (ignore) {}
  }
  function sendWebEvent(eventType, label) {
    postWeb("/api/web/event", webPayload(eventType, label));
  }
  function heartbeat() {
    if (document.visibilityState === "hidden") return;
    postWeb("/api/web/heartbeat", webPayload("heartbeat", ""));
  }
  document.addEventListener("visibilitychange", function () {
    if (document.visibilityState === "visible") heartbeat();
  });
  heartbeat();
  sendWebEvent("page_view", "");
  window.setInterval(heartbeat, 60000);

  // Privacy-safe engagement diagnostics. Never send entered text, titles,
  // email addresses, query values, or other user-provided content to GA4.
  function sendEvent(name, params) {
    if (typeof window.gtag !== "function") return;
    params = params || {};
    params.page_path = window.location.pathname;
    window.gtag("event", name, params);
    var label = params.label || params.control_id || "";
    sendWebEvent(name, label);
  }

  function closest(el, selector) {
    return el && el.closest ? el.closest(selector) : null;
  }

  // Search usage: record that a search was submitted, not the search phrase.
  document.addEventListener("keydown", function (event) {
    if (event.key !== "Enter") return;
    var field = event.target;
    if (!field || !field.matches) return;
    if (field.matches('input[type="search"], input[ type="text" ][placeholder*="search" i], input[placeholder*="search" i], #global-search, #searchInput, #search-input')) {
      sendEvent("site_search", { search_method: "enter" });
    }
  }, true);

  // Player launch intent. This is intentionally not reported as successful playback.
  document.addEventListener("click", function (event) {
    var target = event.target;
    var playControl = closest(target, [
      "[data-action*='play' i]", "[id*='play' i]", "[class*='play' i]",
      "button[aria-label*='play' i]", "a[aria-label*='play' i]"
    ].join(","));
    if (playControl) {
      sendEvent("player_open", {
        control_id: (playControl.id || "").slice(0, 80),
        control_type: playControl.tagName.toLowerCase(),
        label: (playControl.getAttribute("aria-label") || playControl.textContent || playControl.id || "play").trim().slice(0, 100)
      });
      return;
    }

    var link = closest(target, "a[href]");
    if (link && link.href) {
      try {
        var destination = new URL(link.href, window.location.href);
        if (destination.hostname && destination.hostname !== window.location.hostname) {
          sendEvent("outbound_click", { link_domain: destination.hostname, label: (link.getAttribute("aria-label") || link.textContent || "external link").trim().slice(0, 100) });
        } else {
          var label = (link.getAttribute("aria-label") || link.textContent || "").trim().replace(/\\s+/g, " ").slice(0, 100);
          if (label) sendWebEvent("content_click", label);
          if (link.closest("nav, header, .drawer, .navbar, .navigation")) sendWebEvent("navigation_click", label);
        }
      } catch (ignore) {}
    }
  }, true);

  // Capture category/filter and other non-link controls without collecting form input.
  document.addEventListener("click", function (event) {
    var control = closest(event.target, "button, [role='button'], [onclick]");
    if (!control || closest(control, "a[href]") || control.closest("form")) return;
    var label = (control.getAttribute("aria-label") || control.getAttribute("data-title") || control.textContent || control.id || "interactive control").trim().replace(/\s+/g, " ").slice(0, 100);
    if (label && !/play/i.test(label)) sendWebEvent("content_click", label);
  }, true);

  // Native media events provide evidence of actual playback; iframe/embed
  // players remain unverified unless their provider exposes an API.
  var mediaProgress = new WeakSet();
  document.addEventListener("play", function (event) {
    var media = event.target;
    if (!media || !/^(VIDEO|AUDIO)$/.test(media.tagName)) return;
    sendEvent("media_start", { media_type: media.tagName.toLowerCase() });
  }, true);

  document.addEventListener("timeupdate", function (event) {
    var media = event.target;
    if (!media || !/^(VIDEO|AUDIO)$/.test(media.tagName) || mediaProgress.has(media)) return;
    if (media.currentTime >= 10) {
      mediaProgress.add(media);
      sendEvent("media_progress", { media_type: media.tagName.toLowerCase(), progress_seconds: 10 });
    }
  }, true);

  document.addEventListener("error", function (event) {
    var media = event.target;
    if (!media || !/^(VIDEO|AUDIO)$/.test(media.tagName)) return;
    sendEvent("media_error", { media_type: media.tagName.toLowerCase() });
  }, true);

  // Scroll milestones help distinguish page visits from meaningful browsing.
  var milestones = [25, 50, 75, 90];
  var reached = Object.create(null);
  var scrollQueued = false;
  function checkScrollDepth() {
    scrollQueued = false;
    var doc = document.documentElement;
    var maxScroll = Math.max(1, doc.scrollHeight - window.innerHeight);
    var depth = Math.round((window.scrollY / maxScroll) * 100);
    milestones.forEach(function (point) {
      if (depth >= point && !reached[point]) {
        reached[point] = true;
        sendEvent("scroll_depth", { percent_scrolled: point });
      }
    });
  }
  window.addEventListener("scroll", function () {
    if (scrollQueued) return;
    scrollQueued = true;
    window.requestAnimationFrame(checkScrollDepth);
  }, { passive: true });
})();
