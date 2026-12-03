// Checks every internal link, image and #anchor in the built site. Nuxt's build fails on a link to a
// missing page, but not on a missing anchor or image. Links to other sites are never fetched.
//
//   node scripts/check-links.mjs [folder]    # .output/public if not given
import { readdirSync, readFileSync } from 'node:fs'
import { join, relative, sep } from 'node:path'
import { fileURLToPath } from 'node:url'

// nuxt.config.ts's site.url. A link with the full address is checked like any other.
export const SITE = 'https://settee.netlify.app'

const entities = { amp: '&', lt: '<', gt: '>', quot: '"', apos: '\'' }
const decode = text => text
  .replace(/&#x([\da-f]+);/gi, (_, code) => String.fromCodePoint(parseInt(code, 16)))
  .replace(/&#(\d+);/g, (_, code) => String.fromCodePoint(Number(code)))
  .replace(/&(amp|lt|gt|quot|apos);/g, (_, name) => entities[name])

// A comment, or a whole script or style (its first tag kept), or one opening tag.
const tags = /<!--[\s\S]*?-->|<(script|style)\b((?:"[^"]*"|'[^']*'|[^>"'])*)>[\s\S]*?<\/\1\s*>|<[a-z][\w:-]*((?:"[^"]*"|'[^']*'|[^>"'])*)>/gi
const attributes = /(?:^|[\s"'])([^\s"'=<>/]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+))/g

// Read by hand because the pages are our own build's output, and it saves a dependency.
const read = (html) => {
  const ids = new Set()
  const links = new Set()
  for (const [, , script, tag] of html.matchAll(tags)) {
    for (const [, name, ...values] of (script ?? tag ?? '').matchAll(attributes)) {
      const value = decode(values.find(v => v !== undefined) ?? '').trim()
      switch (name.toLowerCase()) {
        case 'id':
          ids.add(value)
          break
        case 'href':
        case 'src':
          links.add(value)
          break
        case 'srcset':
          for (const part of value.split(/,\s+/)) links.add(part.trim().split(/\s+/)[0])
      }
    }
  }
  return { ids, links }
}

// The built site in `root`: each page's ids and links, and the file an address is served from.
export function openSite(root) {
  // A list of names, not a look on disk: a Mac would find a page whatever its case.
  const files = new Set(
    readdirSync(root, { recursive: true, withFileTypes: true })
      .filter(entry => entry.isFile())
      .map(entry => relative(root, join(entry.parentPath, entry.name)).split(sep).join('/')),
  )
  const pages = new Map(
    [...files].filter(file => file.endsWith('.html')).map(file => [file, read(readFileSync(join(root, file), 'utf8'))]),
  )
  // As Netlify serves them: /docs/x is docs/x.html or docs/x/index.html.
  const find = (path) => {
    const name = path.replace(/^\/|\/$/g, '')
    return [name, `${name}.html`, name ? `${name}/index.html` : 'index.html'].find(file => files.has(file))
  }
  return { pages, find }
}

export function checkLinks(root) {
  const { pages, find } = openSite(root)
  const problems = []
  let links = 0
  for (const [page, content] of pages) {
    const address = new URL(page.replace(/(^|\/)index\.html$|\.html$/, '$1'), `${SITE}/`)
    for (const link of content.links) {
      let path
      let anchor
      try {
        const url = new URL(link, address)
        if (url.origin !== SITE) continue
        path = decodeURIComponent(url.pathname)
        anchor = decodeURIComponent(url.hash.slice(1))
      }
      catch {
        problems.push(`${page}: ${link} isn't a valid address`)
        continue
      }
      links++
      const target = link.startsWith('#') ? page : find(path)
      if (!target) problems.push(`${page}: ${link} goes to a page or file that isn't there`)
      else if (anchor && anchor !== 'top' && !pages.get(target)?.ids.has(anchor))
        problems.push(`${page}: ${link} goes to an anchor that isn't on that page`)
    }
  }
  return { pages: pages.size, links, problems }
}

if (import.meta.main) {
  const { pages, links, problems } = checkLinks(
    process.argv[2] ?? fileURLToPath(new URL('../.output/public', import.meta.url)),
  )
  for (const problem of problems) console.error(problem)
  if (!links) console.error('There were no links to check. Was the site built?')
  else console.log(`Checked ${links} links on ${pages} pages: ${problems.length} broken.`)
  process.exitCode = problems.length || !links ? 1 : 0
}
