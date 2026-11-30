// Installs, or updates, a minimal {{image}} macro on a wiki: a stand-in for the one xwiki.org's Documentation
// Application provides, so that page-approval.xwiki's image macro calls render unchanged on a wiki without it, a local
// test wiki for instance. The macro's code is image-macro.xwiki; it lives on the page Sandbox.ImageMacro.
//
// Usage: XWIKI_USER=<user> XWIKI_PASSWORD=<password> node docs/image-macro.cjs [--wiki <id>] <wiki base URL>
//   publish.cjs runs it first with --image-macro.
// The user must be an admin of the wiki: the macro is visible to the whole wiki, and its code runs Velocity and HTML.
// Never install it on a wiki that has the Documentation Application, extensions.xwiki.org included: two macros with
// the id "image" would conflict.
const fs = require('fs');
const path = require('path');

const CODE = path.join(__dirname, 'image-macro.xwiki');
const SPACE = 'Sandbox';
const PAGE = 'ImageMacro';
const MACRO_CLASS = 'XWiki.WikiMacroClass';
const PARAMETER_CLASS = 'XWiki.WikiMacroParameterClass';
const PARAMETERS = [
  { name: 'reference', mandatory: '1', description: 'The image: an attachment of the page, or a full attachment reference.' },
  { name: 'size', mandatory: '0', description: 'small (150px), medium (350px), large (650px) or extra (960px).' },
  { name: 'alt', mandatory: '0', description: 'The alternative text.' },
  { name: 'caption', mandatory: '0', description: 'The caption, shown below the image.' }
];

function xmlEscape(text) {
  return text.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
}

function objectXML(className, properties) {
  const xml = Object.entries(properties)
    .map(([name, value]) => `<property name="${name}"><value>${xmlEscape(value)}</value></property>`).join('');
  return `<object xmlns="http://www.xwiki.org"><className>${className}</className>${xml}</object>`;
}

// Creates the macro page, or brings an existing one to this definition: each object is updated in place where the
// page has one of its class at that position, added otherwise, and objects of either class beyond the definition are
// removed. Running it twice leaves the page as running it once does.
async function install(base, wiki, user, password) {
  const authorization = 'Basic ' + Buffer.from(`${user}:${password}`).toString('base64');
  const pageURL = `${base}/rest/wikis/${encodeURIComponent(wiki)}/spaces/${SPACE}/pages/${PAGE}`;

  async function request(method, url, body, type) {
    const headers = { Authorization: authorization, Accept: 'application/json' };
    if (type) {
      headers['Content-Type'] = type;
    }
    const response = await fetch(url, { method, body, headers });
    if (response.status >= 300) {
      throw new Error(`${method} ${url}: HTTP ${response.status} ${(await response.text()).slice(0, 300)}`);
    }
    return response;
  }

  const page = '<page xmlns="http://www.xwiki.org"><title>Image macro</title><syntax>xwiki/2.1</syntax><content>'
    + xmlEscape('A minimal {{code}}{{image}}{{/code}} macro, a stand-in for the one of xwiki.org\'s Documentation '
      + 'Application, installed by the Page Approval documentation\'s docs/image-macro.cjs.')
    + '</content></page>';
  await request('PUT', pageURL, page, 'application/xml; charset=UTF-8');

  const existing = (await (await request('GET', `${pageURL}/objects`)).json()).objectSummaries || [];
  const numbers = className => existing.filter(o => o.className === className).map(o => o.number).sort((a, b) => a - b);

  async function sync(className, definitions) {
    const present = numbers(className);
    for (let i = 0; i < definitions.length; i++) {
      const xml = objectXML(className, definitions[i]);
      if (i < present.length) {
        await request('PUT', `${pageURL}/objects/${className}/${present[i]}`, xml, 'application/xml; charset=UTF-8');
      } else {
        await request('POST', `${pageURL}/objects`, xml, 'application/xml; charset=UTF-8');
      }
    }
    for (const number of present.slice(definitions.length)) {
      await request('DELETE', `${pageURL}/objects/${className}/${number}`);
    }
  }

  await sync(MACRO_CLASS, [{
    id: 'image',
    name: 'Image',
    description: 'Shows an attached image at a named size, with an optional caption.',
    defaultCategories: 'Content',
    visibility: 'Current Wiki',
    supportsInlineMode: '0',
    contentType: 'No content',
    code: fs.readFileSync(CODE, 'utf8')
  }]);
  await sync(PARAMETER_CLASS, PARAMETERS);
  return `${base}/bin/view/${SPACE}/${PAGE}`;
}

module.exports = { install };

if (require.main === module) {
  const args = process.argv.slice(2);
  let wiki = 'xwiki';
  if (args[0] === '--wiki' && args.length > 1) {
    wiki = args[1];
    args.splice(0, 2);
  }
  const { XWIKI_USER: user, XWIKI_PASSWORD: password } = process.env;
  if (args.length !== 1 || args[0].startsWith('--') || !user || !password) {
    console.error('Usage: XWIKI_USER=... XWIKI_PASSWORD=... node image-macro.cjs [--wiki <id>] <wiki base URL>');
    process.exit(2);
  }
  install(args[0], wiki, user, password)
    .then(url => console.log(`image macro: ${url}`))
    .catch(e => { console.error(e.message || e); process.exit(1); });
}
