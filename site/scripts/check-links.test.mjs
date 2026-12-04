import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import { afterEach, test } from 'node:test'
import { fileURLToPath } from 'node:url'
import { checkLinks, SITE } from './check-links.mjs'

const made = []
afterEach(() => made.splice(0).forEach(folder => rmSync(folder, { recursive: true, force: true })))

const build = (files) => {
  const root = mkdtempSync(join(tmpdir(), 'check-links-'))
  made.push(root)
  for (const [name, content] of Object.entries(files)) {
    mkdirSync(dirname(join(root, name)), { recursive: true })
    writeFileSync(join(root, name), content)
  }
  return root
}

// The problems on a front page with this in it, beside a page and an image to link to.
const problems = html => checkLinks(build({
  'index.html': html,
  'docs.html': '<h2 id="start">Start</h2>',
  'docs/install.html': '<h2 id="fire-tv">Fire TV</h2><h2 id="café">Café</h2>',
  'folder/index.html': '<p>Hi</p>',
  'images/a b.png': '',
})).problems

const works = html => assert.deepEqual(problems(html), [])
const fails = (html, link) => {
  const found = problems(html)
  assert.equal(found.length, 1, JSON.stringify(found))
  assert.ok(found[0].startsWith('index.html: ') && found[0].includes(link), found[0])
}

test('a link to a page works', () => works('<a href="/docs">x</a><a href="/docs/install">x</a><a href="/">x</a>'))
test('a link to a folder with an index works', () => works('<a href="/folder">x</a><a href="/folder/">x</a>'))
test('a link to a file works', () => works('<img src="/images/a%20b.png">'))
test('a missing page fails', () => fails('<a href="/docs/missing">x</a>', '/docs/missing'))
test('a folder with no page of its own fails', () => fails('<a href="/images">x</a>', '/images'))
test('a page in the wrong case fails, even on a Mac', () => fails('<a href="/docs/Install">x</a>', '/docs/Install'))
test('a missing image fails', () => fails('<img src="/images/b.png">', '/images/b.png'))
test('a missing srcset image fails', () => fails('<img srcset="/images/a%20b.png 1x, /images/c.png 2x">', '/images/c.png'))

test('an anchor on another page works', () => works('<a href="/docs/install#fire-tv">x</a>'))
test('an anchor on this page works', () => works('<a href="#here">x</a><h2 id="here">x</h2>'))
test('the top of a page always works', () => works('<a href="#">x</a><a href="#top">x</a>'))
test('an encoded anchor works', () => works('<a href="/docs/install#caf%C3%A9">x</a>'))
test('a missing anchor on another page fails', () => fails('<a href="/docs/install#nope">x</a>', '/docs/install#nope'))
test('a missing anchor on this page fails', () => fails('<a href="#nope">x</a>', '#nope'))
test('an anchor in the wrong case fails', () => fails('<a href="/docs/install#Fire-TV">x</a>', '#Fire-TV'))
test('a class or data attribute is not an anchor', () => fails('<a href="#b">x</a><p class="b" data-id="b">x</p>', '#b'))

test('a query is ignored', () => works('<a href="/docs?x=1&amp;y=2#start">x</a>'))
test('a relative link is worked out from the page', () => {
  works('<a href="docs/install">x</a>')
  fails('<a href="install">x</a>', 'install')
})
test('the site\'s full address counts as a link here', () => {
  works(`<a href="${SITE}/docs">x</a>`)
  fails(`<a href="${SITE}/docs/missing">x</a>`, '/docs/missing')
})
test('other sites and other kinds of link are left alone', () =>
  works('<a href="https://example.com/x">x</a><a href="//example.com/x">x</a><a href="mailto:a@example.com">x</a><img src="data:image/png;base64,AA">'))
test('a link that is not an address fails', () => fails('<a href="/docs/%zz">x</a>', '/docs/%zz'))
test('any kind of quote is read', () => {
  fails('<a href=\'/one\'>x</a>', '/one')
  fails('<a href=/two>x</a>', '/two')
  fails('<a title="a > b" href="/three">x</a>', '/three')
})
test('scripts and comments are not links', () =>
  works('<script>const a = \'<a href="/one">\'</script><!-- <a href="/two"> --><style>a{}</style>'))
test('an id in a script is not an anchor', () => fails('<a href="#x">x</a><script>\'<p id="x">\'</script>', '#x'))
test('links after a script are still read', () => fails('<script src="/docs"></script><a href="/one">x</a>', '/one'))
test('a script file that is missing fails', () => fails('<script src="/gone.js"></script>', '/gone.js'))

test('counts what it checked, so an empty build can\'t pass', () => {
  const { pages, links } = checkLinks(build({ 'index.html': '<a href="/">x</a>' }))
  assert.deepEqual([pages, links], [1, 1])
})
test('the address is the one the site is built for', () => {
  const config = readFileSync(fileURLToPath(new URL('../nuxt.config.ts', import.meta.url)), 'utf8')
  assert.ok(config.includes(`url: '${SITE}'`))
})

const script = fileURLToPath(new URL('check-links.mjs', import.meta.url))
const run = root => spawnSync(process.execPath, [script, root], { encoding: 'utf8' })

test('the command passes, or names the page and link and fails', () => {
  const good = run(build({ 'index.html': '<a href="/">x</a>' }))
  assert.equal(good.status, 0, good.stderr)
  const bad = run(build({ 'index.html': '<a href="/gone">x</a>' }))
  assert.equal(bad.status, 1)
  assert.match(bad.stderr, /index\.html: .*\/gone/)
})
test('the command fails when there is nothing to check', () => {
  assert.equal(run(build({ 'a.txt': '' })).status, 1)
  assert.equal(run(build({ 'index.html': '<p>x</p>' })).status, 1)
  assert.equal(run(join(tmpdir(), 'no-such-build')).status, 1)
})
