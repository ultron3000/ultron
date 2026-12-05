const { onRequest } = require("firebase-functions/v2/https");
const { defineString } = require("firebase-functions/params");
const logger = require("firebase-functions/logger");
const admin = require("firebase-admin");
const crypto = require("node:crypto");

admin.initializeApp();
const db = admin.firestore();
const adminEmails = defineString("CLOUDTV_ADMIN_EMAILS", { default: "" });
const allowedHosts = new Set([
  "cloudtv.store",
  "ultron3000.infinityfree.me",
  "cloudtv.free.je",
  "cloudtv.site.je"
]);

function sendJson(res, status, payload) {
  res.status(status).set("Cache-Control", "no-store").json(payload);
}

async function requireAdmin(req) {
  const header = req.get("authorization") || "";
  const match = header.match(/^Bearer (.+)$/i);
  if (!match) throw new Error("Authentication required");
  const decoded = await admin.auth().verifyIdToken(match[1]);
  const permitted = adminEmails.value().split(",").map(v => v.trim().toLowerCase()).filter(Boolean);
  if (!decoded.email || !permitted.includes(decoded.email.toLowerCase())) {
    throw new Error("This account is not authorised to manage Cloud TV notifications");
  }
  return decoded;
}

function safeDestination(value) {
  let url;
  try { url = new URL(value); } catch { throw new Error("Enter a valid HTTPS destination URL"); }
  if (url.protocol !== "https:" || !allowedHosts.has(url.hostname.toLowerCase())) {
    throw new Error("Destination must use one of the approved Cloud TV domains");
  }
  return url.toString();
}

exports.sendCampaign = onRequest({ cors: true, maxInstances: 3 }, async (req, res) => {
  if (req.method !== "POST") return sendJson(res, 405, { error: "POST required" });
  try {
    const user = await requireAdmin(req);
    const title = String(req.body?.title || "Cloud TV Update").trim().slice(0, 80);
    const body = String(req.body?.body || "").trim().slice(0, 240);
    const destination = safeDestination(String(req.body?.destination || ""));
    const imageUrl = req.body?.imageUrl ? String(req.body.imageUrl).trim() : "";
    if (!body) return sendJson(res, 400, { error: "Add the announcement text first" });
    if (imageUrl && (!imageUrl.startsWith("https://") || imageUrl.length > 1500)) {
      return sendJson(res, 400, { error: "Image must be a valid HTTPS URL" });
    }

    const ref = db.collection("campaigns").doc();
    const trackingUrl = `https://cloudtv-notify.web.app/r/${ref.id}`;
    const campaign = {
      title, body, destination, trackingUrl, imageUrl: imageUrl || null,
      status: "sending", topic: "cloudtv_all", createdAt: admin.firestore.FieldValue.serverTimestamp(),
      createdBy: user.email, sent: 0, clickCount: 0, uniqueClickCount: 0
    };
    await ref.set(campaign);

    const message = {
      topic: "cloudtv_all",
      data: {
        title, body, link: trackingUrl, campaignId: ref.id,
        contentId: String(req.body?.contentId || "").slice(0, 160),
        imageUrl: imageUrl || ""
      },
      android: { priority: "high" }
    };
    try {
      const messageId = await admin.messaging().send(message);
      await ref.update({ status: "sent", sent: 1, messageId, sentAt: admin.firestore.FieldValue.serverTimestamp() });
      logger.info("Cloud TV campaign sent", { campaignId: ref.id, actor: user.email });
      return sendJson(res, 200, { campaignId: ref.id, trackingUrl, status: "sent" });
    } catch (error) {
      await ref.update({ status: "failed", error: String(error.message || error).slice(0, 500) });
      throw error;
    }
  } catch (error) {
    logger.error("Campaign send failed", error);
    const status = /Authentication|authorised/i.test(error.message) ? 403 : 400;
    return sendJson(res, status, { error: error.message || "Unable to send campaign" });
  }
});

exports.listCampaigns = onRequest({ cors: true, maxInstances: 2 }, async (req, res) => {
  if (req.method !== "GET") return sendJson(res, 405, { error: "GET required" });
  try {
    await requireAdmin(req);
    const snap = await db.collection("campaigns").orderBy("createdAt", "desc").limit(50).get();
    const campaigns = snap.docs.map(doc => {
      const d = doc.data();
      return {
        id: doc.id, title: d.title, body: d.body, status: d.status,
        sent: d.sent || 0, clickCount: d.clickCount || 0,
        uniqueClickCount: d.uniqueClickCount || 0,
        createdAt: d.createdAt?.toDate?.().toISOString() || null,
        trackingUrl: d.trackingUrl || null
      };
    });
    return sendJson(res, 200, { campaigns });
  } catch (error) {
    return sendJson(res, 403, { error: error.message || "Not authorised" });
  }
});

exports.trackClick = onRequest({ maxInstances: 10 }, async (req, res) => {
  const campaignId = String(req.path || "").split("/").filter(Boolean).pop();
  if (!campaignId || !/^[A-Za-z0-9_-]{10,80}$/.test(campaignId)) {
    return res.status(404).send("Campaign link not found");
  }
  try {
    const ref = db.collection("campaigns").doc(campaignId);
    const visitorCookie = (req.get("cookie") || "").match(/(?:^|; )ctv_visitor=([A-Za-z0-9_-]{16,80})/);
    const visitorId = visitorCookie?.[1] || crypto.randomBytes(18).toString("base64url");
    const visitorRef = ref.collection("visitors").doc(visitorId);
    let destination = "";
    await db.runTransaction(async tx => {
      const campaignSnap = await tx.get(ref);
      if (!campaignSnap.exists) throw new Error("not-found");
      destination = campaignSnap.get("destination");
      const visitorSnap = await tx.get(visitorRef);
      tx.update(ref, {
        clickCount: admin.firestore.FieldValue.increment(1),
        ...(!visitorSnap.exists ? { uniqueClickCount: admin.firestore.FieldValue.increment(1) } : {})
      });
      if (!visitorSnap.exists) tx.create(visitorRef, { firstSeenAt: admin.firestore.FieldValue.serverTimestamp() });
    });
    if (!visitorCookie) {
      res.set("Set-Cookie", `ctv_visitor=${visitorId}; Max-Age=31536000; Path=/; Secure; SameSite=Lax`);
    }
    res.set("Cache-Control", "no-store").redirect(302, safeDestination(destination));
  } catch (error) {
    if (error.message === "not-found") return res.status(404).send("Campaign link not found");
    logger.error("Tracked link failed", { campaignId, error });
    return res.status(500).send("Unable to open this Cloud TV link");
  }
});
