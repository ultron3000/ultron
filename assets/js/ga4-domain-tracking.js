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
})();
