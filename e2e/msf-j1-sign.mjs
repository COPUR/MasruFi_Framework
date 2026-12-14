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
const context = await browser.newContext({ viewport: { width: 1280, height: 900 } });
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
  // S1: Agent signs in (FAPI2 + DPoP) and prepares Murabaha case -> PENDING_HUMAN_SIGNATURE
  await page.goto(`${baseUrl}/`, { waitUntil: "networkidle", timeout: 20_000 });
  const landedOrigin = new URL(page.url()).origin;
  const expectedOrigin = new URL(baseUrl).origin;
  await page.waitForFunction(
    () => /^Health:\s+(UP|DOWN)\b/.test(document.getElementById("healthBadge")?.textContent || ""),
    undefined,
    { timeout: 10_000 }
  );
  const healthText = await page.textContent("#healthBadge");
  if (landedOrigin !== expectedOrigin || !/UP/i.test(healthText || "")) {
    throw new Error(`Dashboard unavailable: url=${page.url()} health=${healthText}`);
  }

  await page.fill("#operatorUser", creds.agent.username);
  await page.fill("#operatorPassword", creds.agent.password);
  await page.click("#signInBtn");
  await page.waitForFunction(
    () =>
      /^Authenticated as /.test(document.getElementById("sessionStatus")?.textContent || "") &&
      !document.getElementById("runAgentFlowBtn")?.disabled,
    undefined,
    { timeout: 10_000 }
  );
  await page.click("#runAgentFlowBtn");
  await page.waitForFunction(
    () => (document.getElementById("caseStatus")?.textContent || "").includes("PENDING_HUMAN_SIGNATURE"),
    undefined,
    { timeout: 15_000 }
  );
  const caseId = (await page.textContent("#caseIdValue")) || "";
  record("S1_agent_dpop_prepare", caseId.startsWith("mrb-"), `caseId=${caseId}`);

  // S2: Agent token attempts to sign -> 403 Forbidden, status stays PENDING_HUMAN_SIGNATURE, no contract-signed event
  await page.waitForSelector("#agentSignAttemptBtn", { state: "visible", timeout: 5_000 });
  await page.waitForFunction(
    () => !document.getElementById("agentSignAttemptBtn")?.disabled,
    undefined,
    { timeout: 5_000 }
  );
  await page.click("#agentSignAttemptBtn");
  await page.waitForFunction(
    () => (document.getElementById("guardOutcome")?.textContent || "").includes("403"),
    undefined,
    { timeout: 10_000 }
  );
  const s2Guard = (await page.textContent("#guardOutcome")) || "";
  const s2Status = (await page.textContent("#caseStatus")) || "";
  const s2Outbox = (await page.textContent("#outboxList")) || "";
  record(
    "S2_agent_cannot_sign_403",
    s2Guard.includes("403") &&
      s2Status.includes("PENDING_HUMAN_SIGNATURE") &&
      !s2Outbox.includes("evt.msf.murabaha.contract-signed.v1"),
    `guard=${s2Guard} status=${s2Status}`
  );

  // S3: Schedule requested before human signature -> 409 Conflict, 0 instalments
  await page.waitForSelector("#preSignScheduleAttemptBtn", { state: "visible", timeout: 5_000 });
  await page.waitForFunction(
    () => !document.getElementById("preSignScheduleAttemptBtn")?.disabled,
    undefined,
    { timeout: 5_000 }
  );
  await page.click("#preSignScheduleAttemptBtn");
  await page.waitForFunction(
    () => (document.getElementById("guardOutcome")?.textContent || "").includes("409"),
    undefined,
    { timeout: 10_000 }
  );
  const s3Guard = (await page.textContent("#guardOutcome")) || "";
  const s3Status = (await page.textContent("#caseStatus")) || "";
  const s3SchedTotal = ((await page.textContent("#scheduleTotalValue")) || "").trim();
  record(
    "S3_schedule_refused_before_sign_409",
    s3Guard.includes("409") && s3Status.includes("PENDING_HUMAN_SIGNATURE") && s3SchedTotal === "-",
    `guard=${s3Guard} status=${s3Status} scheduleTotal=${s3SchedTotal}`
  );

  // S4: Human customer (ROLE_HUMAN_SIGNER) signs -> CONTRACT_SIGNED + signer metadata -> schedule 200 OK (108000.00 AED)
  await page.fill("#signerUser", creds.signer.username);
  await page.fill("#signerPassword", creds.signer.password);
  await page.click("#signContractBtn");
  await page.waitForFunction(
    () => (document.getElementById("caseStatus")?.textContent || "").includes("CONTRACT_SIGNED"),
    undefined,
    { timeout: 15_000 }
  );
  const signerIdVal = ((await page.textContent("#signerIdValue")) || "").trim();
  const sigRefVal = ((await page.textContent("#signatureRefValue")) || "").trim();
  if (!signerIdVal.includes(creds.signer.username) || !sigRefVal.startsWith("hitl-sig-")) {
    throw new Error(`Missing recorded signer metadata: signerId=${signerIdVal} sigRef=${sigRefVal}`);
  }
  await page.click("#generateScheduleBtn");
  await page.waitForFunction(
    () => (document.getElementById("caseStatus")?.textContent || "").includes("SCHEDULE_ACTIVE"),
    undefined,
    { timeout: 15_000 }
  );
  const totalText = (await page.textContent("#scheduleTotalValue")) || "";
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
  record(
    "S4_human_sign_then_schedule_ok",
    totalText.includes("108000.00 AED") &&
      orderIdx === expectedOrder.length &&
      signerIdVal.includes(creds.signer.username) &&
      sigRefVal.startsWith("hitl-sig-"),
    `signer=${signerIdVal} sigRef=${sigRefVal} total=${totalText}`
  );

  // S5: Prohibited asset (alcohol) under SB-MUR-2026.1 -> REJECTED, SHARIA_REJECTED, contract 409, no contract-prepared event
  await page.waitForSelector("#shariaAssetInput", { state: "visible", timeout: 5_000 });
  await page.fill("#shariaAssetInput", "alcohol");
  await page.fill("#shariaRuleInput", "SB-MUR-2026.1");
  await page.click("#runShariaCheckBtn");
  await page.waitForFunction(
    () => (document.getElementById("shariaGuardStatus")?.textContent || "").includes("SHARIA_REJECTED"),
    undefined,
    { timeout: 15_000 }
  );
  const s5Status = (await page.textContent("#shariaGuardStatus")) || "";
  const s5Detail = (await page.textContent("#shariaGuardDetail")) || "";
  record(
    "S5_sharia_prohibited_asset_rejected",
    s5Status.includes("SHARIA_REJECTED") &&
      s5Detail.includes("REJECTED") &&
      s5Detail.includes("409") &&
      s5Detail.includes("contractPreparedEvent=false"),
    `status=${s5Status} detail=${s5Detail}`
  );

  // S6: Valid asset (car) under unapproved DRAFT rule catalogue SB-MUR-2025.0-DRAFT -> BLOCKED (422), status REQUESTED, no contract-prepared event
  await page.fill("#shariaAssetInput", "car");
  await page.fill("#shariaRuleInput", "SB-MUR-2025.0-DRAFT");
  await page.click("#runShariaCheckBtn");
  await page.waitForFunction(
    () =>
      (document.getElementById("shariaGuardStatus")?.textContent || "").includes("REQUESTED") &&
      (document.getElementById("shariaGuardDetail")?.textContent || "").includes("BLOCKED"),
    undefined,
    { timeout: 15_000 }
  );
  const s6Status = (await page.textContent("#shariaGuardStatus")) || "";
  const s6Detail = (await page.textContent("#shariaGuardDetail")) || "";
  record(
    "S6_sharia_draft_catalogue_blocked",
    s6Status.includes("REQUESTED") &&
      s6Detail.includes("BLOCKED") &&
      s6Detail.includes("422") &&
      s6Detail.includes("contractPreparedEvent=false"),
    `status=${s6Status} detail=${s6Detail}`
  );

  await page.screenshot({ path: path.join(artifactsDir, "msf-j1-sign-green.png"), fullPage: true });
} catch (err) {
  const diag = [
    err.message,
    consoleErrors.length ? `consoleErrors=${consoleErrors.join(" | ")}` : "",
    pageErrors.length ? `pageErrors=${pageErrors.join(" | ")}` : "",
  ].filter(Boolean).join(" ; ");
  record("S_unexpected_error", false, diag);
  try {
    await page.screenshot({ path: path.join(artifactsDir, "msf-j1-sign-red.png"), fullPage: true });
  } catch {}
} finally {
  await browser.close();
}

const passed = steps.filter((s) => s.pass).length;
const summary = { total: steps.length, passed, failed: steps.length - passed, steps };
fs.writeFileSync(path.join(artifactsDir, "msf-j1-sign-result.json"), JSON.stringify(summary, null, 2));
console.log(JSON.stringify({ summary: `${passed}/${steps.length}` }));
process.exit(passed === steps.length && steps.length === 6 ? 0 : 1);
