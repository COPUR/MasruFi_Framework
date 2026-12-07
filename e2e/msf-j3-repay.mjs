import fs from "node:fs";
import path from "node:path";

const playwrightPath = process.env.PLAYWRIGHT_MODULE_PATH || "playwright";
const { chromium } = await import(playwrightPath);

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
    // R1: Agent prepares & human signs + generates 24-month schedule; verify customer repayment controls exist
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
    await page.fill("#signerUser", creds.signer.username);
    await page.fill("#signerPassword", creds.signer.password);
    await page.click("#signContractBtn");
    await page.waitForFunction(
      () => document.getElementById("caseStatus")?.textContent?.trim() === "CONTRACT_SIGNED",
      null,
      { timeout: 15000 }
    );
    await page.click("#generateScheduleBtn");
    await page.waitForFunction(
      () => document.getElementById("caseStatus")?.textContent?.trim() === "SCHEDULE_ACTIVE",
      null,
      { timeout: 15000 }
    );

    const payBtn = page.locator("#payInstalmentBtn");
    if ((await payBtn.count()) === 0) {
      throw new Error("Missing #payInstalmentBtn in /dashboard/");
    }
    const settleBtn = page.locator("#settleEarlyBtn");
    if ((await settleBtn.count()) === 0) {
      throw new Error("Missing #settleEarlyBtn in /dashboard/");
    }
    const balanceEl = page.locator("#outstandingBalanceValue");
    if ((await balanceEl.count()) === 0) {
      throw new Error("Missing #outstandingBalanceValue in /dashboard/");
    }
    await payBtn.waitFor({ state: "visible", timeout: 5000 });
    await settleBtn.waitFor({ state: "visible", timeout: 5000 });
    const initialBalance = (await balanceEl.textContent()).trim();
    record("R1_schedule_and_repay_controls_ready", initialBalance.includes("108000.00"), `caseId=${caseId1} balance=${initialBalance}`);

    // R2: Customer pays instalment 1 in /dashboard/ -> balance drops to 103500.00 AED & event emitted
    await payBtn.click();
    await page.waitForFunction(
      () => (document.getElementById("outstandingBalanceValue")?.textContent || "").includes("103500.00"),
      null,
      { timeout: 15000 }
    );
    const outboxAfterPay = await page.textContent("#outboxList");
    const hasPaidEvent = outboxAfterPay.includes("evt.msf.murabaha.instalment-paid.v1");
    const balAfterPay = (await balanceEl.textContent()).trim();
    record("R2_customer_pays_instalment_1_in_dashboard", hasPaidEvent && balAfterPay.includes("103500.00"), `balance=${balAfterPay} hasPaidEvent=${hasPaidEvent}`);

    // R3 & R4: Browser WebCrypto DPoP checks for late zero-interest charity, unsigned 409, and idempotent retry
    const apiChecks = await page.evaluate(async ({ agentCreds, customerCreds, caseId1 }) => {
      const b64u = (buf) => {
        const bytes = buf instanceof Uint8Array ? buf : new Uint8Array(buf);
        let bin = "";
        for (let i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
        return btoa(bin).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
      };
      const jsonB64u = (obj) => b64u(new TextEncoder().encode(JSON.stringify(obj)));

      async function makeSession(c) {
        const kp = await crypto.subtle.generateKey({ name: "ECDSA", namedCurve: "P-256" }, false, ["sign", "verify"]);
        const jwk = await crypto.subtle.exportKey("jwk", kp.publicKey);
        const pubJwk = { kty: "EC", crv: "P-256", x: jwk.x, y: jwk.y };
        const res = await fetch("/oauth/token", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ username: c.username, password: c.password, dpopJwk: pubJwk }),
        });
        const data = await res.json();
        return { kp, pubJwk, token: data.access_token };
      }

      async function callApi(sess, method, apiPath, body, idemKey) {
        const ath = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(sess.token));
        const hdr = { typ: "dpop+jwt", alg: "ES256", jwk: sess.pubJwk };
        const clm = { jti: crypto.randomUUID(), htm: method, htu: `${window.location.origin}${apiPath.split("?")[0]}`, iat: Math.floor(Date.now() / 1000), ath: b64u(ath) };
        const inp = `${jsonB64u(hdr)}.${jsonB64u(clm)}`;
        const sig = await crypto.subtle.sign({ name: "ECDSA", hash: "SHA-256" }, sess.kp.privateKey, new TextEncoder().encode(inp));
        const headers = {
          Authorization: `DPoP ${sess.token}`,
          DPoP: `${inp}.${b64u(sig)}`,
          "X-FAPI-Interaction-ID": crypto.randomUUID(),
          traceparent: "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
        };
        if (idemKey) headers["Idempotency-Key"] = idemKey;
        if (body !== undefined) headers["Content-Type"] = "application/json";
        const r = await fetch(apiPath, { method, headers, body: body !== undefined ? JSON.stringify(body) : undefined });
        return { status: r.status, data: await r.json().catch(() => ({})) };
      }

      const ag = await makeSession(agentCreds);
      const cu = await makeSession(customerCreds);

      // Late payment on instalment 3 of signed caseId1 (10 days late -> no interest, charity > 0, income == 0)
      const latePay = await callApi(cu, "POST", `/api/v1/msf/murabaha/requests/${caseId1}/instalments/3/pay`, { daysLate: 10 }, `late-${crypto.randomUUID()}`);

      // Idempotent retry on instalment 4 of signed caseId1
      const idemKey = `PAY-J3-1-${crypto.randomUUID()}`;
      const pay4a = await callApi(cu, "POST", `/api/v1/msf/murabaha/requests/${caseId1}/instalments/4/pay`, { daysLate: 0 }, idemKey);
      const pay4b = await callApi(cu, "POST", `/api/v1/msf/murabaha/requests/${caseId1}/instalments/4/pay`, { daysLate: 0 }, idemKey);
      const caseSnap = await callApi(cu, "GET", `/api/v1/msf/murabaha/requests/${caseId1}`);
      const outbox1 = await callApi(cu, "GET", `/api/v1/msf/murabaha/outbox?caseId=${encodeURIComponent(caseId1)}`);
      const paidEventsFor4 = (outbox1.data.events || []).filter((e) => e.ceType === "evt.msf.murabaha.instalment-paid.v1");

      // Unsigned case -> 409 Conflict
      const m = await callApi(ag, "POST", "/api/v1/msf/mandates", {
        agentId: "agent-1", customerId: "cust-1",
        scopes: ["msf:murabaha:request", "msf:murabaha:screen", "msf:murabaha:contract", "msf:murabaha:schedule"],
        maxFinancingMinor: 20000000, dailyAggregateCapMinor: 40000000, currency: "AED",
        allowedAssetCategories: ["VEHICLE"], expiresAt: "2027-12-31T00:00:00Z",
      }, `mnd-uns-${crypto.randomUUID()}`);
      const cUns = await callApi(ag, "POST", "/api/v1/msf/murabaha/requests", {
        mandateId: m.data.mandateId, customerId: "cust-1", assetCategory: "VEHICLE",
        assetDescription: "car", supplierRef: "sup-1", costPriceMinor: 10000000, proposedMarkupMinor: 800000,
        currency: "AED", installmentCount: 24, shariaRuleVersion: "SB-MUR-2026.1",
      }, `req-uns-${crypto.randomUUID()}`);
      await callApi(ag, "POST", `/api/v1/msf/murabaha/requests/${cUns.data.caseId}/screen`, {
        mandateId: m.data.mandateId, supplierOwnershipVerified: true, fixedNonCompoundingPrice: true,
      }, `scr-uns-${crypto.randomUUID()}`);
      await callApi(ag, "POST", `/api/v1/msf/murabaha/requests/${cUns.data.caseId}/contract`, {
        mandateId: m.data.mandateId, assetAcquisitionRef: "acq-uns-1",
      }, `ctr-uns-${crypto.randomUUID()}`);
      const unsPay = await callApi(cu, "POST", `/api/v1/msf/murabaha/requests/${cUns.data.caseId}/instalments/1/pay`, { daysLate: 0 }, `pay-uns-${crypto.randomUUID()}`);

      return {
        lateStatus: latePay.status,
        lateDue: latePay.data.amountDueMinor,
        lateInterest: latePay.data.interestAccruedMinor,
        lateCharity: latePay.data.charityDonationMinor,
        lateIncome: latePay.data.servicerIncomeMinor,
        pay4aStatus: pay4a.status,
        pay4bStatus: pay4b.status,
        samePaymentId: pay4a.data.paymentId && pay4a.data.paymentId === pay4b.data.paymentId,
        accruedInterest: caseSnap.data.accruedInterestMinor,
        paidEventCount: paidEventsFor4.length,
        unsignedPayStatus: unsPay.status,
      };
    }, { agentCreds: creds.agent, customerCreds: creds.signer, caseId1 });

    record(
      "R3_late_zero_interest_charity_and_unsigned_409",
      apiChecks.lateStatus === 201 &&
        apiChecks.lateDue === 450000 &&
        apiChecks.lateInterest === 0 &&
        apiChecks.lateCharity > 0 &&
        apiChecks.lateIncome === 0 &&
        apiChecks.accruedInterest === 0 &&
        apiChecks.unsignedPayStatus === 409,
      JSON.stringify(apiChecks)
    );
    record(
      "R4_idempotent_payment_pays_once",
      apiChecks.pay4aStatus === 201 &&
        apiChecks.pay4bStatus === 201 &&
        apiChecks.samePaymentId &&
        apiChecks.paidEventCount === 3,
      `pay4a=${apiChecks.pay4aStatus} pay4b=${apiChecks.pay4bStatus} sameId=${apiChecks.samePaymentId} events=${apiChecks.paidEventCount}`
    );

    // R5: Fresh case with 2 paid instalments (99000.00 AED left) -> click #settleEarlyBtn in /dashboard/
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
    await page.click("#generateScheduleBtn");
    await page.waitForFunction(
      () => document.getElementById("caseStatus")?.textContent?.trim() === "SCHEDULE_ACTIVE",
      null,
      { timeout: 15000 }
    );
    await payBtn.click();
    await page.waitForFunction(
      () => (document.getElementById("outstandingBalanceValue")?.textContent || "").includes("103500.00"),
      null,
      { timeout: 15000 }
    );
    await payBtn.click();
    await page.waitForFunction(
      () => (document.getElementById("outstandingBalanceValue")?.textContent || "").includes("99000.00"),
      null,
      { timeout: 15000 }
    );
    await settleBtn.click();
    await page.waitForFunction(
      () => document.getElementById("caseStatus")?.textContent?.trim() === "SETTLED",
      null,
      { timeout: 15000 }
    );
    const balSettled = (await balanceEl.textContent()).trim();
    const guardOut = (await page.textContent("#guardOutcome")).trim();
    const outboxSettled = await page.textContent("#outboxList");
    const hasSettledEvt = outboxSettled.includes("evt.msf.murabaha.case-settled.v1");
    record(
      "R5_early_settlement_zero_penalty",
      balSettled.includes("0.00") && guardOut.includes("99000.00") && hasSettledEvt,
      `caseId=${caseId2} balance=${balSettled} guard=${guardOut} settledEvt=${hasSettledEvt}`
    );

    await page.screenshot({ path: path.join(screenshotDir, "msf-j3-repay.png"), fullPage: true });
    const passed = results.filter((r) => r.pass).length;
    console.log(JSON.stringify({ summary: `${passed}/${results.length}` }));
    if (passed !== results.length) process.exit(1);
  } catch (err) {
    record("MSF_J3_REPAY_FAILURE", false, err.message);
    try { await page.screenshot({ path: path.join(screenshotDir, "msf-j3-repay-fail.png"), fullPage: true }); } catch {}
    process.exit(1);
  } finally {
    await browser.close();
  }
}

main();
