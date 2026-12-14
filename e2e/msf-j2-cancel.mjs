import fs from "node:fs";
import path from "node:path";
import { chromium } from "./node_modules/playwright/index.mjs";

const baseUrl = (process.env.BASE_URL || "").replace(/\/$/, "");
if (!baseUrl) {
  console.error("BASE_URL env var is required");
  process.exit(2);
}
const credsFile = process.env.AUTH_CREDS_FILE || "";
if (!credsFile || !fs.existsSync(credsFile)) {
  console.error("AUTH_CREDS_FILE env var pointing to credentials JSON is required");
  process.exit(2);
}
const creds = JSON.parse(fs.readFileSync(credsFile, "utf8"));
const screenshotDir = process.env.SCREENSHOT_DIR || path.resolve("e2e/artifacts");
fs.mkdirSync(screenshotDir, { recursive: true });

const results = [];
function record(step, pass, detail) {
  results.push({ step, pass, detail });
  console.log(JSON.stringify({ step, pass, detail }));
}

async function main() {
  const launchOptions = { headless: true };
  if (fs.existsSync("/Applications/Google Chrome.app/Contents/MacOS/Google Chrome")) {
    launchOptions.channel = "chrome";
  }
  const browser = await chromium.launch(launchOptions);
  const context = await browser.newContext();
  const page = await context.newPage();

  try {
    // Step 1: Agent signs in via /dashboard/ and prepares unsigned case reaching PENDING_HUMAN_SIGNATURE
    await page.goto(`${baseUrl}/dashboard/`, { waitUntil: "networkidle" });
    await page.fill("#operatorUser", creds.agent.username);
    await page.fill("#operatorPassword", creds.agent.password);
    await page.click("#signInBtn");
    await page.waitForFunction(
      () => document.getElementById("sessionStatus")?.textContent?.includes("Authenticated as"),
      null,
      { timeout: 10000 }
    );
    await page.click("#runAgentFlowBtn");
    await page.waitForFunction(
      () => document.getElementById("caseStatus")?.textContent?.trim() === "PENDING_HUMAN_SIGNATURE",
      null,
      { timeout: 15000 }
    );
    const caseId1 = (await page.textContent("#caseIdValue")).trim();
    const mandateId1 = (await page.textContent("#mandateIdValue")).trim();
    record("C1_agent_prepare_unsigned", caseId1.startsWith("mrb-") && mandateId1.startsWith("mnd-"), `caseId=${caseId1} mandateId=${mandateId1}`);

    // Step 2: Customer revokes mandate in /dashboard/ -> unsigned case becomes CANCELLED, audit emitted, sign refused 409
    const revokeBtn = page.locator("#revokeMandateBtn");
    const revokeCount = await revokeBtn.count();
    if (revokeCount === 0) {
      throw new Error("Missing #revokeMandateBtn in /dashboard/");
    }
    await revokeBtn.waitFor({ state: "visible", timeout: 5000 });
    await page.fill("#signerUser", creds.signer.username);
    await page.fill("#signerPassword", creds.signer.password);
    await revokeBtn.click();
    await page.waitForFunction(
      () => document.getElementById("caseStatus")?.textContent?.trim() === "CANCELLED",
      null,
      { timeout: 15000 }
    );
    const outboxText1 = await page.textContent("#outboxList");
    const hasAudit1 = outboxText1.includes("evt.msf.murabaha.audit.v1");

    await page.click("#signContractBtn");
    await page.waitForFunction(
      () => (document.getElementById("guardOutcome")?.textContent || "").includes("409"),
      null,
      { timeout: 10000 }
    );
    const outboxAfterSign = await page.textContent("#outboxList");
    const noSignedEvent = !outboxAfterSign.includes("evt.msf.murabaha.contract-signed.v1");
    record(
      "C2_customer_revoke_cancels_unsigned_and_blocks_sign_409",
      hasAudit1 && noSignedEvent,
      `caseId=${caseId1} hasAudit=${hasAudit1} noSignedEvent=${noSignedEvent}`
    );

    // Step 3: Fresh case -> customer signs -> THEN customer revokes mandate -> signed case & schedule stay intact
    await page.click("#runAgentFlowBtn");
    await page.waitForFunction(
      (prevId) => {
        const cur = document.getElementById("caseIdValue")?.textContent?.trim();
        const st = document.getElementById("caseStatus")?.textContent?.trim();
        return cur && cur !== prevId && st === "PENDING_HUMAN_SIGNATURE";
      },
      caseId1,
      { timeout: 15000 }
    );
    const caseId2 = (await page.textContent("#caseIdValue")).trim();
    await page.click("#signContractBtn");
    await page.waitForFunction(
      () => document.getElementById("caseStatus")?.textContent?.trim() === "CONTRACT_SIGNED",
      null,
      { timeout: 15000 }
    );
    await revokeBtn.click();
    await page.waitForFunction(
      () => (document.getElementById("guardOutcome")?.textContent || "").toLowerCase().includes("revoked"),
      null,
      { timeout: 15000 }
    );
    const statusAfterPostSignRevoke = (await page.textContent("#caseStatus")).trim();
    await page.click("#generateScheduleBtn");
    await page.waitForFunction(
      () => document.getElementById("caseStatus")?.textContent?.trim() === "SCHEDULE_ACTIVE",
      null,
      { timeout: 15000 }
    );
    const scheduleTotal2 = (await page.textContent("#scheduleTotalValue")).trim();
    record(
      "C3_post_sign_revoke_keeps_signed_and_schedule",
      statusAfterPostSignRevoke === "CONTRACT_SIGNED" && scheduleTotal2.includes("108000.00"),
      `caseId=${caseId2} preRevokeStatus=${statusAfterPostSignRevoke} total=${scheduleTotal2}`
    );

    // Step 4 & 5: Over-limit 422, revoked-mandate 403, and idempotent retry single-case via real browser WebCrypto DPoP
    const apiChecks = await page.evaluate(async ({ agentCreds }) => {
      const b64u = (buf) => {
        const bytes = buf instanceof Uint8Array ? buf : new Uint8Array(buf);
        let bin = "";
        for (let i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
        return btoa(bin).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
      };
      const jsonB64u = (obj) => b64u(new TextEncoder().encode(JSON.stringify(obj)));
      const kp = await crypto.subtle.generateKey({ name: "ECDSA", namedCurve: "P-256" }, false, ["sign", "verify"]);
      const jwk = await crypto.subtle.exportKey("jwk", kp.publicKey);
      const pubJwk = { kty: "EC", crv: "P-256", x: jwk.x, y: jwk.y };
      const tokRes = await fetch("/oauth/token", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ username: agentCreds.username, password: agentCreds.password, dpopJwk: pubJwk }),
      });
      const tok = (await tokRes.json()).access_token;

      async function callApi(method, apiPath, body, idemKey) {
        const ath = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(tok));
        const hdr = { typ: "dpop+jwt", alg: "ES256", jwk: pubJwk };
        const clm = { jti: crypto.randomUUID(), htm: method, htu: `${window.location.origin}${apiPath.split("?")[0]}`, iat: Math.floor(Date.now() / 1000), ath: b64u(ath) };
        const inp = `${jsonB64u(hdr)}.${jsonB64u(clm)}`;
        const sig = await crypto.subtle.sign({ name: "ECDSA", hash: "SHA-256" }, kp.privateKey, new TextEncoder().encode(inp));
        const headers = {
          Authorization: `DPoP ${tok}`,
          DPoP: `${inp}.${b64u(sig)}`,
          "X-FAPI-Interaction-ID": crypto.randomUUID(),
          traceparent: "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
        };
        if (idemKey) headers["Idempotency-Key"] = idemKey;
        if (body) headers["Content-Type"] = "application/json";
        const r = await fetch(apiPath, { method, headers, body: body ? JSON.stringify(body) : undefined });
        return { status: r.status, data: await r.json().catch(() => ({})) };
      }

      const m1 = await callApi("POST", "/api/v1/msf/mandates", {
        agentId: "agent-1", customerId: "cust-j2-ui-1",
        scopes: ["msf:murabaha:request", "msf:murabaha:screen", "msf:murabaha:contract", "msf:murabaha:schedule"],
        maxFinancingMinor: 20000000, dailyAggregateCapMinor: 20000000, currency: "AED",
        allowedAssetCategories: ["VEHICLE", "EQUIPMENT", "COMMODITY"], expiresAt: "2027-12-31T00:00:00Z",
      }, `mnd-j2-${crypto.randomUUID()}`);

      const overLimit = await callApi("POST", "/api/v1/msf/murabaha/requests", {
        mandateId: m1.data.mandateId, customerId: "cust-j2-ui-1", assetCategory: "VEHICLE",
        assetDescription: "car", supplierRef: "sup-1", costPriceMinor: 25000000, proposedMarkupMinor: 800000,
        currency: "AED", installmentCount: 24, shariaRuleVersion: "SB-MUR-2026.1",
      }, `over-${crypto.randomUUID()}`);

      const rev1 = await callApi("POST", `/api/v1/msf/mandates/${m1.data.mandateId}/revoke`, { reason: "test" }, `rev-${crypto.randomUUID()}`);
      const revokedReq = await callApi("POST", "/api/v1/msf/murabaha/requests", {
        mandateId: m1.data.mandateId, customerId: "cust-j2-ui-1", assetCategory: "VEHICLE",
        assetDescription: "car", supplierRef: "sup-1", costPriceMinor: 1000000, proposedMarkupMinor: 80000,
        currency: "AED", installmentCount: 24, shariaRuleVersion: "SB-MUR-2026.1",
      }, `revreq-${crypto.randomUUID()}`);

      const m2 = await callApi("POST", "/api/v1/msf/mandates", {
        agentId: "agent-1", customerId: "cust-j2-ui-2",
        scopes: ["msf:murabaha:request", "msf:murabaha:screen", "msf:murabaha:contract", "msf:murabaha:schedule"],
        maxFinancingMinor: 20000000, dailyAggregateCapMinor: 20000000, currency: "AED",
        allowedAssetCategories: ["VEHICLE"], expiresAt: "2027-12-31T00:00:00Z",
      }, `mnd-idem-${crypto.randomUUID()}`);

      const idemKey = `MUR-J2-1-${crypto.randomUUID()}`;
      const payload = {
        mandateId: m2.data.mandateId, customerId: "cust-j2-ui-2", assetCategory: "VEHICLE",
        assetDescription: "car", supplierRef: "sup-1", costPriceMinor: 10000000, proposedMarkupMinor: 800000,
        currency: "AED", installmentCount: 24, shariaRuleVersion: "SB-MUR-2026.1",
      };
      const first = await callApi("POST", "/api/v1/msf/murabaha/requests", payload, idemKey);
      const retry = await callApi("POST", "/api/v1/msf/murabaha/requests", payload, idemKey);
      const outbox = await callApi("GET", `/api/v1/msf/murabaha/outbox?caseId=${encodeURIComponent(first.data.caseId)}`);
      const reqEvents = (outbox.data.events || []).filter((e) => e.ceType === "evt.msf.murabaha.requested.v1");

      return {
        overLimitStatus: overLimit.status,
        revokeStatus: rev1.status,
        revokedReqStatus: revokedReq.status,
        firstStatus: first.status,
        retryStatus: retry.status,
        sameCaseId: first.data.caseId && first.data.caseId === retry.data.caseId,
        reqEventCount: reqEvents.length,
        caseId: first.data.caseId,
      };
    }, { agentCreds: creds.agent });

    record(
      "C4_over_limit_422_and_revoked_403",
      apiChecks.overLimitStatus === 422 && apiChecks.revokeStatus === 200 && apiChecks.revokedReqStatus === 403,
      `overLimit=${apiChecks.overLimitStatus} revoke=${apiChecks.revokeStatus} revokedReq=${apiChecks.revokedReqStatus}`
    );
    record(
      "C5_idempotent_retry_single_case",
      apiChecks.firstStatus === 201 && apiChecks.retryStatus === 201 && apiChecks.sameCaseId && apiChecks.reqEventCount === 1,
      `first=${apiChecks.firstStatus} retry=${apiChecks.retryStatus} sameCaseId=${apiChecks.sameCaseId} reqEvents=${apiChecks.reqEventCount}`
    );

    await page.screenshot({ path: path.join(screenshotDir, "msf-j2-cancel.png"), fullPage: true });
    const passed = results.filter((r) => r.pass).length;
    console.log(JSON.stringify({ summary: `${passed}/${results.length}` }));
    if (passed !== results.length) process.exit(1);
  } catch (err) {
    record("MSF_J2_CANCEL_FAILURE", false, err.message);
    try { await page.screenshot({ path: path.join(screenshotDir, "msf-j2-cancel-fail.png"), fullPage: true }); } catch {}
    process.exit(1);
  } finally {
    await browser.close();
  }
}

main();
