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
const screenshotDir = process.env.SCREENSHOT_DIR || "/tmp/msf-dash-screenshots";
fs.mkdirSync(screenshotDir, { recursive: true });

const results = [];
function record(step, pass, detail) {
  results.push({ step, pass, detail });
  console.log(JSON.stringify({ step, pass, detail }));
}

async function runA11yAndLayoutAudit(page, viewportLabel) {
  return page.evaluate((label) => {
    const htmlLang = document.documentElement.getAttribute("lang");
    const h1Count = document.querySelectorAll("h1").length;
    const hasMain = Boolean(document.querySelector("main#main-content"));
    const hasHeader = Boolean(document.querySelector("header"));
    const hasNav = Boolean(document.querySelector("nav"));
    const hasFooter = Boolean(document.querySelector("footer"));
    const skipLink = document.querySelector("a.skip-link[href='#main-content']");
    const scrollWidth = document.documentElement.scrollWidth;
    const innerWidth = window.innerWidth;

    const smallTargets = [];
    for (const el of document.querySelectorAll("button, input, nav a")) {
      const style = window.getComputedStyle(el);
      if (style.display === "none" || style.visibility === "hidden") continue;
      const rect = el.getBoundingClientRect();
      if (rect.height < 44) {
        smallTargets.push(`${el.tagName}:${el.id || el.textContent?.trim()}=${Math.round(rect.height)}px`);
      }
      if (el.tagName === "INPUT") {
        const hasLabel = Boolean(el.getAttribute("aria-label") || document.querySelector(`label[for='${el.id}']`));
        if (!hasLabel) {
          smallTargets.push(`missing-label:${el.id}`);
        }
      }
    }

    const kpiCount = document.querySelectorAll("[data-kpi-owner]").length;
    const missingSource = Array.from(document.querySelectorAll("[data-kpi-owner]"))
      .filter((el) => !el.getAttribute("data-kpi-source"))
      .length;

    return {
      label,
      htmlLang,
      h1Count,
      hasMain,
      hasHeader,
      hasNav,
      hasFooter,
      hasSkipLink: Boolean(skipLink),
      noOverflow: scrollWidth <= innerWidth,
      scrollWidth,
      innerWidth,
      smallTargets,
      kpiCount,
      missingSource,
    };
  }, viewportLabel);
}

async function main() {
  const launchOptions = { headless: true };
  if (fs.existsSync("/Applications/Google Chrome.app/Contents/MacOS/Google Chrome")) {
    launchOptions.channel = "chrome";
  }
  const browser = await chromium.launch(launchOptions);

  try {
    // D1: Mobile 360px responsive + WCAG 2.2 AA touch target / landmark audit
    const mobileCtx = await browser.newContext({ viewport: { width: 360, height: 800 } });
    const mobilePage = await mobileCtx.newPage();
    await mobilePage.goto(`${baseUrl}/dashboard/`, { waitUntil: "networkidle" });
    const mobileAudit = await runA11yAndLayoutAudit(mobilePage, "mobile-360");
    await mobilePage.screenshot({
      path: path.join(screenshotDir, "msf-16-mobile-360.png"),
      fullPage: true,
    });
    const mobileOk =
      mobileAudit.htmlLang === "en" &&
      mobileAudit.h1Count === 1 &&
      mobileAudit.hasMain &&
      mobileAudit.hasHeader &&
      mobileAudit.hasNav &&
      mobileAudit.hasFooter &&
      mobileAudit.hasSkipLink &&
      mobileAudit.noOverflow &&
      mobileAudit.smallTargets.length === 0 &&
      mobileAudit.kpiCount >= 8 &&
      mobileAudit.missingSource === 0;
    record("D1_mobile_360_responsive_wcag", mobileOk, JSON.stringify(mobileAudit));
    if (!mobileOk) {
      throw new Error(`Mobile 360px audit failed: ${JSON.stringify(mobileAudit)}`);
    }
    await mobileCtx.close();

    // D2: Desktop 1280px responsive + theme toggle + live OpenAPI KPI data
    const desktopCtx = await browser.newContext({ viewport: { width: 1280, height: 800 } });
    const page = await desktopCtx.newPage();
    await page.goto(`${baseUrl}/dashboard/`, { waitUntil: "networkidle" });

    const beforeTheme = await page.evaluate(() => ({
      theme: document.documentElement.dataset.theme || "dark",
      bg: window.getComputedStyle(document.body).backgroundColor,
    }));
    await page.click("#themeToggleBtn");
    const afterTheme = await page.evaluate(() => ({
      theme: document.documentElement.dataset.theme || "dark",
      bg: window.getComputedStyle(document.body).backgroundColor,
    }));
    const themeChanged = beforeTheme.theme !== afterTheme.theme && beforeTheme.bg !== afterTheme.bg;
    record("D2_theme_toggle_dark_light", themeChanged, `${beforeTheme.theme}(${beforeTheme.bg})->${afterTheme.theme}(${afterTheme.bg})`);
    if (!themeChanged) {
      throw new Error("Theme toggle did not update theme or computed background color");
    }
    // Toggle back to dark default before screenshot
    await page.click("#themeToggleBtn");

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
    await page.click("#refreshKpisBtn");
    await page.waitForFunction(
      () => {
        const apps = document.getElementById("kpiApplications")?.textContent?.trim();
        const rule = document.getElementById("kpiShariaRule")?.textContent?.trim();
        const avail = document.getElementById("kpiAvailability")?.textContent?.trim();
        return apps && apps !== "-" && Number(apps) >= 1 && rule?.includes("SB-MUR-") && avail === "UP";
      },
      null,
      { timeout: 10000 }
    );

    const desktopAudit = await runA11yAndLayoutAudit(page, "desktop-1280");
    const kpiSnapshot = await page.evaluate(() => ({
      apps: document.getElementById("kpiApplications")?.textContent?.trim(),
      rule: document.getElementById("kpiShariaRule")?.textContent?.trim(),
      funnel: document.getElementById("kpiSigningFunnel")?.textContent?.trim(),
      perf: document.getElementById("kpiPaymentPerformance")?.textContent?.trim(),
      avail: document.getElementById("kpiAvailability")?.textContent?.trim(),
      latency: document.getElementById("kpiLatencyMs")?.textContent?.trim(),
      errRate: document.getElementById("kpiErrorRate")?.textContent?.trim(),
      outbox: document.getElementById("kpiOutboxDepth")?.textContent?.trim(),
    }));
    await page.screenshot({
      path: path.join(screenshotDir, "msf-16-desktop-1280.png"),
      fullPage: true,
    });
    const desktopOk =
      desktopAudit.noOverflow &&
      desktopAudit.smallTargets.length === 0 &&
      Number(kpiSnapshot.apps) >= 1 &&
      kpiSnapshot.rule.includes("SB-MUR-") &&
      kpiSnapshot.avail === "UP" &&
      kpiSnapshot.latency.endsWith("ms") &&
      Number(kpiSnapshot.outbox) >= 1;
    record("D3_desktop_1280_live_kpis", desktopOk, JSON.stringify(kpiSnapshot));
    if (!desktopOk) {
      throw new Error(`Desktop 1280px live KPI check failed: ${JSON.stringify({ desktopAudit, kpiSnapshot })}`);
    }
    await desktopCtx.close();

    console.log(JSON.stringify({ summary: `${results.filter((r) => r.pass).length}/${results.length}` }));
  } finally {
    await browser.close();
  }
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
