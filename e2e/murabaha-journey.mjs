import fs from "node:fs";
import path from "node:path";
import { createRequire } from "node:module";

const require = createRequire(import.meta.url);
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
const e2eDir = path.dirname(new URL(import.meta.url).pathname);
const artifactsDir = process.env.ARTIFACTS_DIR || path.join(e2eDir, "artifacts");
fs.mkdirSync(artifactsDir, { recursive: true });

const steps = [];
function record(id, pass, detail) {
  const row = { step: id, pass: Boolean(pass), detail: String(detail ?? "").slice(0, 1200) };
  steps.push(row);
  console.log(JSON.stringify(row));
  return row.pass;
}

const launchOptions = { headless: true };
if (fs.existsSync("/Applications/Google Chrome.app/Contents/MacOS/Google Chrome")) {
  launchOptions.channel = "chrome";
}

const browser = await chromium.launch(launchOptions);
const context = await browser.newContext({ viewport: { width: 1280, height: 860 } });
const page = await context.newPage();

const consoleErrors = [];
const pageErrors = [];
page.on("console", (msg) => {
  if (msg.type() === "error") {
    consoleErrors.push(msg.text());
  }
});
page.on("pageerror", (err) => {
  pageErrors.push(err.message);
});

try {
  // 1. Entry redirect stays on same origin and loads operator console
  await page.goto(`${baseUrl}/`, { waitUntil: "networkidle", timeout: 20_000 });
  const landedOrigin = new URL(page.url()).origin;
  const expectedOrigin = new URL(baseUrl).origin;
  const sameOrigin = landedOrigin === expectedOrigin && page.url().includes("/dashboard");
  await page.waitForFunction(
    () => /^Health:\s*(UP|DOWN)/i.test(document.getElementById("healthBadge")?.textContent || ""),
    undefined,
    { timeout: 10_000 }
  );
  const healthText = await page.textContent("#healthBadge");
  record("J1_same_origin_dashboard", sameOrigin && /UP/i.test(healthText || ""), `url=${page.url()} health=${healthText}`);

  // 2. Unauthenticated API request must fail closed (401)
  const unauthStatus = await page.evaluate(async () => {
    const res = await fetch("/api/v1/msf/murabaha/outbox");
    return res.status;
  });
  record("J2_unauth_fail_closed", unauthStatus === 401, `status=${unauthStatus}`);

  // 3. Wrong operator credentials must be rejected
  await page.fill("#operatorUser", creds.agent.username);
  await page.fill("#operatorPassword", "wrong-password-check");
  await page.click("#signInBtn");
  await page.waitForSelector("#authError", { state: "visible", timeout: 10_000 });
  const authErrText = await page.textContent("#authError");
  record("J3_bad_password_refused", Boolean(authErrText && authErrText.trim().length > 0), authErrText);

  // 4. Sign in with valid agent credentials (Bearer + DPoP bound in WebCrypto)
  await page.fill("#operatorUser", creds.agent.username);
  await page.fill("#operatorPassword", creds.agent.password);
  await page.click("#signInBtn");
  await page.waitForFunction(
    () => /^Authenticated as /.test(document.getElementById("sessionStatus")?.textContent || "")
      && !document.getElementById("runAgentFlowBtn")?.disabled,
    undefined,
    { timeout: 10_000 }
  );
  record("J4_agent_dpop_login", true, await page.textContent("#sessionStatus"));

  // 5. Execute P0 Murabaha Agent Journey: Mandate -> Request -> Sharia Screen -> Prepare Contract
  await page.click("#runAgentFlowBtn");
  await page.waitForFunction(
    () => (document.getElementById("caseStatus")?.textContent || "").includes("PENDING_HUMAN_SIGNATURE"),
    undefined,
    { timeout: 15_000 }
  );
  const caseId = await page.textContent("#caseIdValue");
  record("J5_murabaha_prepared", Boolean(caseId && caseId.startsWith("mrb-")), `caseId=${caseId}`);

  // 6. Dual-control HITL Human Signer sign-in & signature approval
  await page.fill("#signerUser", creds.signer.username);
  await page.fill("#signerPassword", creds.signer.password);
  await page.click("#signContractBtn");
  await page.waitForFunction(
    () => (document.getElementById("caseStatus")?.textContent || "").includes("CONTRACT_SIGNED"),
    undefined,
    { timeout: 15_000 }
  );
  record("J6_human_signer_hitl", true, await page.textContent("#caseStatus"));

  // 7. Generate 24-month repayment schedule & verify 108000.00 AED total + CloudEvents outbox
  await page.click("#generateScheduleBtn");
  await page.waitForFunction(
    () => (document.getElementById("caseStatus")?.textContent || "").includes("SCHEDULE_ACTIVE"),
    undefined,
    { timeout: 15_000 }
  );
  const totalText = await page.textContent("#scheduleTotalValue");
  const outboxTypes = await page.$$eval("#outboxList li", (items) =>
    items.map((li) => (li.textContent || "").split("|")[0].trim())
  );
  const expectedOrder = [
    "evt.msf.murabaha.requested.v1",
    "evt.msf.murabaha.sharia-screened.v1",
    "evt.msf.murabaha.contract-prepared.v1",
    "evt.msf.murabaha.contract-signed.v1",
    "evt.msf.murabaha.schedule-generated.v1",
  ];
  let orderIdx = 0;
  for (const ceType of outboxTypes) {
    if (ceType === expectedOrder[orderIdx]) {
      orderIdx += 1;
      if (orderIdx === expectedOrder.length) break;
    }
  }
  const hasOrderedEvents =
    outboxTypes.length >= expectedOrder.length && orderIdx === expectedOrder.length;
  record(
    "J7_schedule_and_outbox",
    (totalText || "").includes("108000.00 AED") && hasOrderedEvents,
    `total=${totalText} outbox=${outboxTypes.join(" -> ")}`
  );
  await page.screenshot({ path: path.join(artifactsDir, "msf-murabaha-green.png"), fullPage: true });
} catch (err) {
  let authErr = "";
  let journeyErr = "";
  try {
    authErr = (await page.textContent("#authError")) || "";
    journeyErr = (await page.textContent("#journeyError")) || "";
  } catch {}
  const diag = [
    err.message,
    authErr ? `authError=${authErr}` : "",
    journeyErr ? `journeyError=${journeyErr}` : "",
    consoleErrors.length ? `consoleErrors=${consoleErrors.join(" | ")}` : "",
    pageErrors.length ? `pageErrors=${pageErrors.join(" | ")}` : "",
  ].filter(Boolean).join(" ; ");
  record("J_unexpected_error", false, diag);
  try {
    await page.screenshot({ path: path.join(artifactsDir, "msf-murabaha-red.png"), fullPage: true });
  } catch {}
} finally {
  await browser.close();
}

const passed = steps.filter((s) => s.pass).length;
const summary = { total: steps.length, passed, failed: steps.length - passed, steps };
fs.writeFileSync(path.join(artifactsDir, "smoke-result.json"), JSON.stringify(summary, null, 2));
console.log(JSON.stringify({ summary: `${passed}/${steps.length}` }));
process.exit(passed === steps.length && steps.length === 7 ? 0 : 1);
