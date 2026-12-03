// Copies the app's fonts, their licences and Settee's mark into public/, unmodified, so the app's
// copies stay the only ones in the repo. Also makes the privacy page from docs/PRIVACY.md. Runs before
// every build and dev server.
import { cpSync, mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { basename, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { privacyPage } from './privacy-page.mjs'

const site = fileURLToPath(new URL('..', import.meta.url))
const repo = join(site, '..')
const main = join(repo, 'app/src/main')

const copies = {
  'public/fonts': [
    'res/font/young_serif_regular.ttf',
    'res/font/alegreya_sans_medium.ttf',
    'res/font/alegreya_sans_bold.ttf',
    'assets/licences/FONTS.md',
    'assets/licences/young-serif-OFL.txt',
    'assets/licences/alegreya-sans-OFL.txt',
  ].map(path => join(main, path)),
  'public/brand': [join(repo, 'tools/launcher-art/settee-icon.svg')],
}

for (const [folder, files] of Object.entries(copies)) {
  const target = join(site, folder)
  rmSync(target, { recursive: true, force: true })
  mkdirSync(target, { recursive: true })
  for (const file of files) cpSync(file, join(target, basename(file)))
}

const privacy = readFileSync(join(repo, 'docs/PRIVACY.md'), 'utf8')
writeFileSync(join(site, 'content/docs/10.privacy.md'), privacyPage(privacy))
