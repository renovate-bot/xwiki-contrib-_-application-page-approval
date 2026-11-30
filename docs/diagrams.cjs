// Renders each docs/diagram-*.svg to the PNG of the same name, which page-approval.xwiki shows through the image macro
// and publish.cjs attaches like the screenshots. Each SVG is drawn at the width of the image macro size it is shown at
// (650, "large"), and rendered at that width, never scaled: xwiki.org's documentation guide asks for it, since a
// rescaled image blurs. The PNGs are committed, so that publishing needs no browser; run this after editing an SVG.
//
// Usage: [PLAYWRIGHT=<path to a playwright package>] node docs/diagrams.cjs
const { chromium } = require(process.env.PLAYWRIGHT || 'playwright');
const fs = require('fs');
const path = require('path');

(async () => {
  const browser = await chromium.launch();
  const page = await browser.newPage({ deviceScaleFactor: 1 });
  for (const name of fs.readdirSync(__dirname).filter(f => /^diagram-.*\.svg$/.test(f)).sort()) {
    const svg = fs.readFileSync(path.join(__dirname, name), 'utf8');
    await page.setContent(`<!doctype html><html><body style="margin:0">${svg}</body></html>`);
    const out = path.join(__dirname, name.replace(/\.svg$/, '.png'));
    await page.locator('svg').first().screenshot({ path: out });
    console.log(`${name} -> ${path.basename(out)}`);
  }
  await browser.close();
})().catch(e => { console.error(e.message || e); process.exit(1); });
