import assert from 'node:assert/strict'
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { after, test } from 'node:test'
import { fileURLToPath } from 'node:url'
import sharp from 'sharp'
import { copyScreenshots } from './copy-screenshots.mjs'

const root = mkdtempSync(join(tmpdir(), 'copy-screenshots-'))
after(() => rmSync(root, { recursive: true, force: true }))
const repo = join(root, 'repo')
const images = join(root, 'images')
mkdirSync(join(repo, 'shots'), { recursive: true })
writeFileSync(
  join(repo, 'shots/one.png'),
  await sharp({ create: { width: 1920, height: 1080, channels: 3, background: '#1a1416' } }).png().toBuffer(),
)

test('writes each screenshot to its page, in the format its name says, at its own size', async () => {
  await copyScreenshots({ front: { 'live.webp': 'shots/one.png' }, player: { 'bar.png': 'shots/one.png' } }, { repo, images })
  const live = await sharp(readFileSync(join(images, 'front/live.webp'))).metadata()
  assert.deepEqual([live.format, live.width, live.height], ['webp', 1920, 1080])
  assert.equal((await sharp(readFileSync(join(images, 'player/bar.png'))).metadata()).format, 'png')
})

test('leaves other images in the folder alone', async () => {
  const other = join(images, 'other')
  mkdirSync(other)
  writeFileSync(join(other, 'photo.png'), 'by hand')
  await copyScreenshots({ other: { 'live.webp': 'shots/one.png' } }, { repo, images })
  assert.equal(readFileSync(join(other, 'photo.png'), 'utf8'), 'by hand')
})

test('names every missing screenshot and writes nothing', async () => {
  const manifest = { late: { 'a.webp': 'shots/one.png', 'b.webp': 'shots/gone.png', 'c.webp': 'shots/lost.png' } }
  await assert.rejects(copyScreenshots(manifest, { repo, images }), /shots\/gone\.png[\s\S]*shots\/lost\.png/)
  assert.ok(!existsSync(join(images, 'late')))
})

test('every screenshot in screenshots.json is in public/images', () => {
  const site = fileURLToPath(new URL('..', import.meta.url))
  const manifest = JSON.parse(readFileSync(join(site, 'screenshots.json'), 'utf8'))
  for (const [page, files] of Object.entries(manifest)) {
    for (const name of Object.keys(files)) {
      assert.ok(existsSync(join(site, 'public/images', page, name)), `run npm run screenshots: ${page}/${name}`)
    }
  }
})
