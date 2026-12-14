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
const screenshotDir = process.env.SCREENSHOT_DIR || "/tmp/msf-contracts-screenshots";
fs.mkdirSync(screenshotDir, { recursive: true });

const results = [];
function record(step, pass, detail) {
  results.push({ step, pass, detail });
  console.log(JSON.stringify({ step, pass, detail }));
}

async function checkLayoutAndTargets(page) {
  return page.evaluate(() => {
    const scrollWidth = document.documentElement.scrollWidth;
    const innerWidth = window.innerWidth;
    const smallTargets = [];
    for (const el of document.querySelectorAll("#contracts-section button, #contracts-section a")) {
      const style = window.getComputedStyle(el);
      if (style.display === "none" || style.visibility === "hidden") continue;
      if (el.getBoundingClientRect().height < 44) {
        smallTargets.push(el.id || el.textContent?.trim());
      }
    }
    return {
      noOverflow: scrollWidth <= innerWidth,
      scrollWidth,
      innerWidth,
      smallTargets,
    };
  });
}

async function main() {
  const launchOptions = { headless: true };
  if (fs.existsSync("/Applications/Google Chrome.app/Contents/MacOS/Google Chrome")) {
    launchOptions.channel = "chrome";
  }
  const browser = await chromium.launch(launchOptions);
  try {
    // M1: Desktop 1280px sign-in + live 6 Islamic contract catalog via OpenAPI DPoP endpoint
    const desktopCtx = await browser.newContext({ viewport: { width: 1280, height: 800 } });
    const page = await desktopCtx.newPage();
    await page.goto(`${baseUrl}/dashboard/`, { waitUntil: "networkidle" });
    await page.fill("#operatorUser", creds.agent.username);
    await page.fill("#operatorPassword", creds.agent.password);
    await page.click("#signInBtn");
    await page.waitForFunction(
      () => document.getElementById("sessionStatus")?.textContent?.includes("Authenticated as")
        && !document.getElementById("loadContractsBtn")?.disabled,
      null,
      { timeout: 10000 }
    );
    await page.click("#loadContractsBtn");
    await page.waitForFunction(
      () => {
        const items = document.querySelectorAll("#contractCatalogList li[data-contract-type]");
        return items.length === 6;
      },
      null,
      { timeout: 10000 }
    );

    const types = await page.$$eval("#contractCatalogList li[data-contract-type]", (els) =>
      els.map((el) => el.getAttribute("data-contract-type"))
    );
    const expectedTypes = ["MURABAHA", "QARD_HASSAN", "IJARAH", "MUSHARAKAH", "ISTISNA", "SALAM"];
    const hasAllSix = expectedTypes.every((t) => types.includes(t));
    const desktopLayout = await checkLayoutAndTargets(page);
    await page.screenshot({
      path: path.join(screenshotDir, "msf-14-contracts-desktop.png"),
      fullPage: true,
    });
    const m1Pass = hasAllSix && desktopLayout.noOverflow && desktopLayout.smallTargets.length === 0;
    record("M1_desktop_six_contract_catalog", m1Pass, JSON.stringify({ types, desktopLayout }));
    if (!m1Pass) {
      throw new Error(`Desktop 6-contract catalog check failed: ${JSON.stringify({ types, desktopLayout })}`);
    }
    await desktopCtx.close();

    // M2: Mobile 360px zero overflow & touch targets
    const mobileCtx = await browser.newContext({ viewport: { width: 360, height: 800 } });
    const mobilePage = await mobileCtx.newPage();
    await mobilePage.goto(`${baseUrl}/dashboard/`, { waitUntil: "networkidle" });
    await mobilePage.fill("#operatorUser", creds.agent.username);
    await mobilePage.fill("#operatorPassword", creds.agent.password);
    await mobilePage.click("#signInBtn");
    await mobilePage.waitForFunction(
      () => document.querySelectorAll("#contractCatalogList li[data-contract-type]").length === 6,
      null,
      { timeout: 10000 }
    );
    const mobileLayout = await checkLayoutAndTargets(mobilePage);
    await mobilePage.screenshot({
      path: path.join(screenshotDir, "msf-14-contracts-mobile.png"),
      fullPage: true,
    });
    const m2Pass = mobileLayout.noOverflow && mobileLayout.smallTargets.length === 0;
    record("M2_mobile_360_six_contract_catalog", m2Pass, JSON.stringify(mobileLayout));
    if (!m2Pass) {
      throw new Error(`Mobile 360px 6-contract check failed: ${JSON.stringify(mobileLayout)}`);
    }
    await mobileCtx.close();

    console.log(JSON.stringify({ summary: `${results.filter((r) => r.pass).length}/${results.length}` }));
  } finally {
    await browser.close();
  }
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
