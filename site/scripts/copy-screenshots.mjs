// Copies the screenshots listed in screenshots.json into public/images/<page>/, where they're
// committed. Run `npm run screenshots` by hand when a screen changes: a build never runs it.
//
// Each is re-encoded as its new name says, because the app's PNGs are up to 3 MB each.
import { existsSync, mkdirSync, readFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import sharp from 'sharp'

/** `manifest` is `{ page: { 'name.webp': 'path/in/the/repo.png' } }`. */
export async function copyScreenshots(manifest, { repo, images }) {
  const copies = Object.entries(manifest).flatMap(([page, files]) =>
    Object.entries(files).map(([name, source]) => ({ source, from: join(repo, source), to: join(images, page, name) })))

  const missing = copies.filter(({ from }) => !existsSync(from)).map(({ source }) => source)
  if (missing.length) throw new Error(`No such screenshot:\n${missing.join('\n')}`)

  for (const { from, to } of copies) {
    mkdirSync(dirname(to), { recursive: true })
    const image = sharp(from)
    await (to.endsWith('.webp') ? image.webp({ quality: 82, effort: 6 }) : image).toFile(to)
  }
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const site = fileURLToPath(new URL('..', import.meta.url))
  const manifest = JSON.parse(readFileSync(join(site, 'screenshots.json'), 'utf8'))
  await copyScreenshots(manifest, { repo: join(site, '..'), images: join(site, 'public/images') })
}
