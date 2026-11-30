// Takes the screenshots of page-approval.xwiki from a wiki with Page Approval and its demo installed, right after the
// demo's Setup, which leaves each scenario page used here in the state shown: ExportCrmContacts approved with a newer
// draft, RunMonthEndPayroll awaiting approval, ClosePayrollPeriod archived. The walkthrough changes some of them.
//
// Each image is captured at exactly the width of the {{image}} macro size page-approval.xwiki shows it at (SIZES), by
// resizing the window until the captured element has that width and cropping, never by scaling: xwiki.org's
// documentation guide asks for it, since a rescaled screenshot blurs. The element a screenshot is about gets the
// guide's red box, RGB 255, 0, 0.
//
// Usage: XWIKI_PASSWORD=<password> [XWIKI_USER=Admin] [PLAYWRIGHT=<path to a playwright package>] \
//          node docs/screenshots.cjs http://localhost:8200/xwiki docs
// The user must be a wiki admin, so that every approver action shows.
const { chromium } = require(process.env.PLAYWRIGHT || 'playwright');

const [base, out] = process.argv.slice(2);
const password = process.env.XWIKI_PASSWORD || process.env.XWIKI_PASS;
if (!base || !out || !password) {
  console.error('Usage: XWIKI_PASSWORD=... [XWIKI_USER=Admin] node screenshots.cjs <wiki base URL, ending in /xwiki> '
    + '<output directory>');
  process.exit(2);
}
const auth = 'Basic ' + Buffer.from((process.env.XWIKI_USER || 'Admin') + ':' + password).toString('base64');
// The widths of the image macro's named sizes on xwiki.org.
const SIZES = { small: 150, medium: 350, large: 650, extra: 960 };
// English labels whatever the wiki's or the user's default language.
const view = (path, query = '') => `${base}/bin/view/${path}?language=en${query}`;
const crm = 'APV-Demo/Applications/CRM/ExportCrmContacts/';
const payroll = 'APV-Demo/Applications/Payroll/';

(async () => {
  const browser = await chromium.launch();
  const context = await browser.newContext({
    viewport: { width: 1280, height: 900 }, locale: 'en-US', deviceScaleFactor: 1,
    extraHTTPHeaders: { Authorization: auth }
  });
  const page = await context.newPage();

  // The draft is the page's latest version, whatever its number.
  const rest = await context.request.get(
    `${base}/rest/wikis/xwiki/spaces/APV-Demo/spaces/Applications/spaces/CRM/spaces/ExportCrmContacts/pages/WebHome`,
    { headers: { Accept: 'application/json' } });
  const draft = (await rest.json()).version;

  async function open(url, height = 900) {
    await page.goto(url, { waitUntil: 'networkidle' });
    await page.waitForTimeout(500);
  }

  // Resizes the window until the element has the given width; the layout is fluid, so a few steps reach it.
  async function fitWidth(url, selector, width, height = 900) {
    let windowWidth = 1280;
    for (let i = 0; i < 5; i++) {
      await page.setViewportSize({ width: windowWidth, height });
      await open(url);
      const box = await page.locator(selector).first().boundingBox();
      if (Math.round(box.width) === width) {
        break;
      }
      windowWidth += width - Math.round(box.width);
    }
  }

  // Draws a red box around the union of the given elements' boxes, a few pixels outside them.
  async function redBox(...selectors) {
    const boxes = [];
    for (const selector of selectors) {
      boxes.push(await page.locator(selector).first().boundingBox());
    }
    const x = Math.min(...boxes.map(b => b.x)) - 4, y = Math.min(...boxes.map(b => b.y)) - 4;
    const right = Math.max(...boxes.map(b => b.x + b.width)) + 4, bottom = Math.max(...boxes.map(b => b.y + b.height)) + 4;
    await page.evaluate(({ x, y, w, h }) => {
      const box = document.createElement('div');
      box.style.cssText = `position:absolute;left:${x + window.scrollX}px;top:${y + window.scrollY}px;width:${w}px;`
        + `height:${h}px;border:2px solid rgb(255,0,0);box-sizing:border-box;pointer-events:none;z-index:100000`;
      document.body.appendChild(box);
    }, { x, y, w: right - x, h: bottom - y });
  }

  async function shot(file, clip) {
    await page.screenshot({ path: `${out}/${file}`, clip });
    console.log(file, Math.round(clip.width) + 'x' + Math.round(clip.height), page.url());
  }

  // The page header and the status indicator below it, the indicator boxed, at the large size.
  async function header(url, file) {
    await fitWidth(url, '#mainContentArea', SIZES.large);
    await redBox('.approval-indicator');
    const title = await page.locator('#document-title').boundingBox();
    const indicator = await page.locator('.approval-indicator').boundingBox();
    const main = await page.locator('#mainContentArea').boundingBox();
    const y = title.y - 10;
    await shot(file, { x: main.x, y, width: SIZES.large, height: indicator.y + indicator.height + 14 - y });
  }

  // The whole main column, up to maxHeight, at the given size.
  async function column(url, file, width, maxHeight = 2200) {
    await fitWidth(url, '#mainContentArea', width);
    const box = await page.locator('#mainContentArea').boundingBox();
    await page.setViewportSize({ width: page.viewportSize().width, height: Math.ceil(Math.min(box.y + box.height, maxHeight)) + 20 });
    await page.waitForTimeout(300);
    return page.locator('#mainContentArea').boundingBox();
  }

  await header(view(crm), 'status-approved-newer-draft.png');
  await header(view(crm, `&rev=${draft}`), 'status-draft-readers-see.png');
  await header(view(payroll + 'RunMonthEndPayroll/'), 'status-awaiting-approval.png');
  await header(view(payroll + 'ClosePayrollPeriod/'), 'status-archived.png');

  // The more actions menu, opened on a version awaiting approval, so that its Approval group holds every approver
  // action: the medium size, from the menu's button down to the end of the Approval group, which is boxed.
  await page.setViewportSize({ width: 1280, height: 900 });
  await open(view(payroll + 'RunMonthEndPayroll/'));
  await page.locator('#tmMoreActions > button.dropdown-toggle').click();
  const menu = page.locator('#tmMoreActions > .dropdown-menu');
  await menu.waitFor();
  const approvalHeader = '#tmMoreActions > .dropdown-menu > dt:has-text("Approval")';
  const approvalItems = approvalHeader + ' + dd';
  await redBox(approvalHeader, approvalItems);
  const button = await page.locator('#tmMoreActions > button.dropdown-toggle').boundingBox();
  const menuBox = await menu.boundingBox();
  const items = await page.locator(approvalItems).boundingBox();
  const right = Math.max(menuBox.x + menuBox.width, button.x + button.width) + 6;
  await shot('approval-menu.png', { x: right - SIZES.medium, y: button.y - 8, width: SIZES.medium,
    height: items.y + items.height + 14 - (button.y - 8) });

  let box = await column(view(crm + 'Approvals'), 'approval-history.png', SIZES.large);
  await shot('approval-history.png', { x: box.x, y: box.y, width: SIZES.large, height: box.height });

  // The administration section, whole, with its entry in the administration menu boxed.
  box = await column(`${base}/bin/admin/XWiki/XWikiPreferences?language=en&section=approval`, 'administration.png',
    SIZES.extra);
  await redBox('#panel-body-content a.list-group-item.active');
  await shot('administration.png', { x: box.x, y: box.y, width: SIZES.extra, height: box.height });

  // The dashboard at the extra size, cut after its eighth row.
  await fitWidth(view('XWiki/PageApproval/'), '#mainContentArea', SIZES.extra, 1200);
  await page.waitForTimeout(1500);
  const main = await page.locator('#mainContentArea').boundingBox();
  const row = await page.locator('#mainContentArea tbody tr').nth(7).boundingBox();
  await shot('approval-dashboard.png', { x: main.x, y: main.y, width: SIZES.extra, height: row.y + row.height + 2 - main.y });

  await browser.close();
})().catch(e => { console.error(e); process.exit(1); });
