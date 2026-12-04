import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import { afterEach, test } from 'node:test'
import { fileURLToPath } from 'node:url'

const made = []
afterEach(() => made.splice(0).forEach(folder => rmSync(folder, { recursive: true, force: true })))

const good = {
  'HelpTopic.kt': `/** A topic. */
enum class HelpTopic(val slug: String) {
    XTREAM("providers/xtream"),

    // A heading on a page.
    ABOUT("settings#about"),
    TROUBLESHOOTING("troubleshooting"),
    ;

    val url = "x"
}
`,
  'ERRORS.md': '| Trigger | Code |\n|---|---|\n| HTTP 403 | P1 |\n',
  'site/docs/providers/xtream.html': '<h2 id="start">Start</h2>',
  'site/docs/settings.html': '<h2 id="about">About</h2>',
  'site/docs/troubleshooting.html': '<h3><span id="P1">P1</span></h3>',
}

const script = fileURLToPath(new URL('check-help.mjs', import.meta.url))
// Runs the command as the Site job does. A null in `changes` removes that file.
const run = (changes = {}) => {
  const root = mkdtempSync(join(tmpdir(), 'check-help-'))
  made.push(root)
  for (const [name, content] of Object.entries({ ...good, ...changes })) {
    if (content === null) continue
    mkdirSync(dirname(join(root, name)), { recursive: true })
    writeFileSync(join(root, name), content)
  }
  return spawnSync(process.execPath,
    [script, join(root, 'HelpTopic.kt'), join(root, 'ERRORS.md'), join(root, 'site')], { encoding: 'utf8' })
}
const fails = (changes, message) => {
  const { status, stderr } = run(changes)
  assert.equal(status, 1, stderr)
  assert.match(stderr, message)
}
const table = change => ({ 'HelpTopic.kt': change(good['HelpTopic.kt']) })

test('passes when every page and anchor is there', () => {
  const { status, stdout, stderr } = run()
  assert.equal(status, 0, stderr)
  assert.match(stdout, /4 Help links/)
})

test('a removed page fails', () =>
  fails({ 'site/docs/providers/xtream.html': null }, /XTREAM: \/docs\/providers\/xtream /))
test('a renamed page fails, even if only its case changed', () =>
  fails({ 'site/docs/providers/xtream.html': null, 'site/docs/providers/Xtream.html': '' }, /XTREAM/))
test('a removed anchor fails', () =>
  fails({ 'site/docs/settings.html': '<h2 id="about-us">About</h2>' }, /ABOUT: \/docs\/settings#about /))
test('a removed error entry fails', () =>
  fails({ 'site/docs/troubleshooting.html': '<h3>P1</h3>' }, /P1: \/docs\/troubleshooting#P1 /))
test('an error entry in the wrong case fails', () =>
  fails({ 'site/docs/troubleshooting.html': '<i id="p1"></i>' }, /P1: \/docs\/troubleshooting#P1 /))
test('a removed troubleshooting page fails', () =>
  fails({ 'site/docs/troubleshooting.html': null }, /TROUBLESHOOTING: /))

test('an empty table fails', () =>
  fails(table(() => 'enum class HelpTopic(val slug: String) {\n    ;\n}\n'), /no topics/))
test('a missing table fails', () => fails(table(() => 'object Other\n'), /no topics/))
test('a table that never ends fails', () => fails(table(text => text.replace('    ;\n', '')), /can't read/i))
test('a topic it can\'t read fails rather than being skipped', () => {
  fails(table(text => text.replace('"settings#about"', 'SETTINGS + "#about"')), /can't read.*ABOUT/i)
  fails(table(text => text.replace('ABOUT("settings#about"),', 'ABOUT(\n        "settings#about",\n    ),')), /can't read/i)
  fails(table(text => text.replace('ABOUT("settings#about"),', 'ABOUT("gone"), B("settings"),')), /can't read/i)
})
test('a table without the troubleshooting page fails', () =>
  fails(table(text => text.replace('TROUBLESHOOTING(', 'TROUBLE(')), /no TROUBLESHOOTING/))
test('no error codes fails', () => fails({ 'ERRORS.md': '# Errors\n' }, /no codes/))
test('a site that wasn\'t built fails', () =>
  fails({
    'site/docs/providers/xtream.html': null, 'site/docs/settings.html': null, 'site/docs/troubleshooting.html': null,
  }, /Was the site built/))
