import assert from 'node:assert/strict'
import { execFileSync, spawnSync } from 'node:child_process'
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import { after, test } from 'node:test'
import { fileURLToPath } from 'node:url'

const script = fileURLToPath(new URL('netlify-ignore.sh', import.meta.url))
const repo = mkdtempSync(join(tmpdir(), 'netlify-ignore-'))
after(() => rmSync(repo, { recursive: true, force: true }))

// Git sets GIT_DIR and friends when it runs a hook, which would point these at the real repo.
const env = Object.fromEntries(Object.entries(process.env).filter(([key]) => !key.startsWith('GIT_')))
const git = (...args) => execFileSync('git', args, { cwd: repo, env, encoding: 'utf8' }).trim()

const commit = (file) => {
  mkdirSync(dirname(join(repo, file)), { recursive: true })
  writeFileSync(join(repo, file), file)
  git('add', '.')
  git('-c', 'user.name=t', '-c', 'user.email=t@example.com', 'commit', '-qm', file)
  return git('rev-parse', 'HEAD')
}

git('init', '-q')
const first = commit('site/netlify.toml')
const app = commit('app/Main.kt')
const otherDoc = commit('docs/ERRORS.md')
const privacy = commit('docs/PRIVACY.md')
const site = commit('site/content/docs/index.md')

const SKIP = 0
const BUILD = 1
const run = (cached, current, cwd = join(repo, 'site')) =>
  spawnSync('sh', [script], { cwd, env: { ...env, CACHED_COMMIT_REF: cached, COMMIT_REF: current } }).status

test('skips when only the app or another doc changed', () => {
  assert.equal(run(first, app), SKIP)
  assert.equal(run(first, otherDoc), SKIP)
})
test('builds when the privacy page changed', () => assert.equal(run(otherDoc, privacy), BUILD))
test('builds when the site changed', () => assert.equal(run(privacy, site), BUILD))
test('builds when the site changed in any commit since the last build', () => assert.equal(run(first, site), BUILD))
test('builds the first time, when the cached commit is the current one', () => assert.equal(run(site, site), BUILD))
test('builds when there is no cached commit', () => assert.equal(run('', site), BUILD))
test('builds when the cached commit is gone', () => assert.equal(run('0'.repeat(40), site), BUILD))
test('works from the repo root too', () => {
  assert.equal(run(first, app, repo), SKIP)
  assert.equal(run(privacy, site, repo), BUILD)
})
