// Updates the Page Approval documentation page on a wiki: its content, from page-approval.xwiki, and the images it shows
// as attachments, each image the page references and no other. Optionally takes the screenshots again first.
//
// Usage: XWIKI_USER=<user> XWIKI_PASSWORD=<password> node docs/publish.cjs [options] <wiki base URL> <page path>
//   <wiki base URL>  ending in /xwiki, e.g. https://extensions.xwiki.org/xwiki or http://localhost:8200/xwiki
//   <page path>      the page's location, its segments separated by slashes, e.g. "Extension/Page Approval Application"
//                    or "Sandbox/PageApprovalDoc"; the page is non-terminal, the WebHome of that last segment
// Options:
//   --wiki <id>          the wiki holding the page (default: xwiki; extensions.xwiki.org is the "extensions" wiki)
//   --title <title>      also set the page's title; left out, an existing page keeps its own
//   --preview            for a wiki without xwiki.org's {{image}} macro (Documentation Application): each one is
//                        published as plain wiki syntax, the image at its size and its caption below it, and each
//                        link to an Extension.* page as the extensions.xwiki.org URL
//   --image-macro        for a wiki without that macro too, but keeping the {{image}} calls: first install, or update,
//                        the minimal stand-in of image-macro.cjs on the wiki (the user must be its admin); never on a
//                        wiki that has the Documentation Application, whose own image macro it would conflict with
//   --screenshots <url>  take the screenshots again first, from the demo wiki at <url> (see screenshots.cjs), as
//                        DEMO_USER (default Admin) with DEMO_PASSWORD
//
// The page's other content, its objects (the extension's description on extensions.xwiki.org) included, is kept, and
// attachments the page no longer references are left in place.
const fs = require('fs');
const path = require('path');
const { execFileSync } = require('child_process');

const docs = __dirname;
const SOURCE = path.join(docs, 'page-approval.xwiki');
// The widths of the image macro's named sizes on xwiki.org.
const SIZES = { small: 150, medium: 350, large: 650, extra: 960 };

function usage(message) {
  if (message) {
    console.error(message);
  }
  console.error('Usage: XWIKI_USER=... XWIKI_PASSWORD=... node publish.cjs [--wiki <id>] [--title <title>] [--preview] '
    + '[--image-macro] [--screenshots <demo wiki URL>] <wiki base URL> <page path>');
  process.exit(2);
}

const options = { wiki: 'xwiki' };
const positional = [];
const args = process.argv.slice(2);
for (let i = 0; i < args.length; i++) {
  if (args[i] === '--preview' || args[i] === '--image-macro') {
    options[args[i] === '--preview' ? 'preview' : 'imageMacro'] = true;
  } else if (['--wiki', '--title', '--screenshots'].includes(args[i])) {
    if (i + 1 >= args.length) {
      usage(`${args[i]} needs a value`);
    }
    options[args[i].slice(2)] = args[++i];
  } else if (args[i].startsWith('--')) {
    usage(`Unknown option ${args[i]}`);
  } else {
    positional.push(args[i]);
  }
}
if (positional.length !== 2) {
  usage();
}
if (options.preview && options.imageMacro) {
  usage('--preview and --image-macro are alternatives: --preview removes the {{image}} calls --image-macro renders.');
}
const [base, pagePath] = positional;
const { XWIKI_USER: user, XWIKI_PASSWORD: password } = process.env;
if (!user || !password) {
  usage('XWIKI_USER and XWIKI_PASSWORD must be set.');
}

// The parameters of a {{image .../}} macro call, as a map.
function parameters(call) {
  const result = {};
  for (const [, name, value] of call.matchAll(/(\w+)="((?:[^"~]|~.)*)"/g)) {
    result[name] = value.replace(/~(.)/g, '$1');
  }
  return result;
}

const IMAGE = /\{\{image\s[^}]*?\/\}\}/g;

// The image macro as XWiki's own figure, for wikis without the Documentation Application. The caption and the alt are
// kept, and the size becomes the width it stands for.
function preview(content) {
  // Links to other extensions are references to pages of extensions.xwiki.org, which another wiki does not hold:
  // they become that site's URLs.
  content = content.replace(/>>Extension\.([^\]|]+)\]\]/g, (link, reference) => {
    const segments = ['Extension', ...reference.split('.')];
    const nested = segments[segments.length - 1] === 'WebHome';
    const pathSegments = (nested ? segments.slice(0, -1) : segments).map(encodeURIComponent);
    return `>>https://extensions.xwiki.org/xwiki/bin/view/${pathSegments.join('/')}${nested ? '/' : ''}]]`;
  });
  return content.replace(IMAGE, call => {
    const p = parameters(call);
    const width = SIZES[p.size] ? ` width="${SIZES[p.size]}"` : '';
    const alt = p.alt ? ` alt="${p.alt.replace(/"/g, '~"')}"` : '';
    const image = `[[image:${p.reference}||${(alt + width).trim()}]]`;
    // A group of plain wiki syntax rather than the {{figure}} macro, an extension many wikis lack; the caption takes
    // the skin's hint style.
    return p.caption ? `(((\n${image}\n\n(% class="xHint" %)${p.caption}\n)))` : image;
  });
}

function xmlEscape(text) {
  return text.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
}

(async () => {
  if (options.screenshots) {
    if (!process.env.DEMO_PASSWORD) {
      usage('--screenshots needs DEMO_PASSWORD, the password of the demo wiki\'s user.');
    }
    execFileSync(process.execPath, [path.join(docs, 'screenshots.cjs'), options.screenshots, docs], {
      stdio: 'inherit',
      env: { ...process.env, XWIKI_USER: process.env.DEMO_USER || 'Admin', XWIKI_PASSWORD: process.env.DEMO_PASSWORD }
    });
  }

  let content = fs.readFileSync(SOURCE, 'utf8');
  const images = [...new Set([...content.matchAll(IMAGE)].map(m => parameters(m[0]).reference))];
  const missing = images.filter(image => !fs.existsSync(path.join(docs, image)));
  if (missing.length) {
    console.error(`Referenced but not in ${docs}: ${missing.join(', ')}`);
    process.exit(1);
  }
  if (options.preview) {
    content = preview(content);
  }
  if (options.imageMacro) {
    console.log(`image macro: ${await require('./image-macro.cjs').install(base, options.wiki, user, password)}`);
  }

  // The page is non-terminal: every segment of its path is a space, and the page is that last space's WebHome, as
  // extension pages are, and as a page with children has to be. A trailing WebHome in the path is the same page.
  const segments = pagePath.split('/').filter(s => s !== '');
  if (segments[segments.length - 1] === 'WebHome') {
    segments.pop();
  }
  if (segments.length < 1) {
    usage('The page path needs at least one segment.');
  }
  const pageURL = `${base}/rest/wikis/${encodeURIComponent(options.wiki)}/`
    + segments.map(s => `spaces/${encodeURIComponent(s)}/`).join('') + 'pages/WebHome';
  const authorization = 'Basic ' + Buffer.from(`${user}:${password}`).toString('base64');

  async function put(url, body, type) {
    const response = await fetch(url, { method: 'PUT', body, headers: { Authorization: authorization, 'Content-Type': type } });
    if (![200, 201, 202, 204].includes(response.status)) {
      throw new Error(`PUT ${url}: HTTP ${response.status} ${(await response.text()).slice(0, 300)}`);
    }
    return response.status;
  }

  const title = options.title ? `<title>${xmlEscape(options.title)}</title>` : '';
  const xml = `<page xmlns="http://www.xwiki.org">${title}<syntax>xwiki/2.1</syntax>`
    + `<content>${xmlEscape(content)}</content></page>`;
  console.log(`page: HTTP ${await put(pageURL, xml, 'application/xml; charset=UTF-8')}`);
  for (const image of images) {
    const status = await put(`${pageURL}/attachments/${encodeURIComponent(image)}`,
      fs.readFileSync(path.join(docs, image)), 'image/png');
    console.log(`${image}: HTTP ${status}`);
  }
  console.log(`${base}/bin/view/${segments.map(encodeURIComponent).join('/')}/`);
})().catch(e => { console.error(e.message || e); process.exit(1); });
