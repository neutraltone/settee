// Checks that every page and #anchor the app's Help links to is in the built site: the topics in
// HelpTopic.kt, and an entry for each error code. A redirect doesn't count: the table should name the new page.
//
//   node scripts/check-help.mjs [HelpTopic.kt ERRORS.md folder]
import { existsSync, readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { codesIn } from './check-error-codes.mjs'
import { openSite } from './check-links.mjs'

// The topics in the enum, by name. A line it can't read is a problem, so no topic is skipped unnoticed.
export function topicsIn(kotlin) {
  const topics = new Map()
  const problems = []
  const lines = kotlin.split(/\r?\n/)
  const start = lines.indexOf('enum class HelpTopic(val slug: String) {')
  let ended = start < 0
  for (const line of start < 0 ? [] : lines.slice(start + 1)) {
    const text = line.trim()
    if (text === ';') {
      ended = true
      break
    }
    if (!text || text.startsWith('//')) continue
    const [, name, slug] = text.match(/^([A-Z][A-Z0-9_]*)\("([a-z0-9/-]+(?:#[\w-]+)?)"\),$/) ?? []
    if (name) topics.set(name, slug)
    else problems.push(`Can't read this line of HelpTopic.kt: ${text}`)
  }
  if (!ended) problems.push('Can\'t read HelpTopic.kt: its topics don\'t end with a ; on its own line')
  if (!topics.size) problems.push('HelpTopic.kt has no topics. Has the table moved or changed shape?')
  return { topics, problems }
}

export function checkHelp(kotlin, errors, root) {
  const { topics, problems } = topicsIn(kotlin)
  const links = new Map(topics)
  const troubleshooting = topics.get('TROUBLESHOOTING')
  if (!troubleshooting) problems.push('HelpTopic.kt has no TROUBLESHOOTING, which every error links to')
  // docs/ERRORS.md stands in for ErrorCode.kt: ErrorCodesTest keeps them the same.
  const codes = codesIn(errors)
  if (!codes.size) problems.push('docs/ERRORS.md has no codes. Has its Code column gone?')
  if (troubleshooting) for (const code of codes) links.set(code, `${troubleshooting}#${code}`)

  if (!existsSync(root)) problems.push(`${root} isn't there. Was the site built?`)
  else {
    const site = openSite(root)
    for (const [name, slug] of links) {
      const [path, anchor] = `/docs/${slug}`.split('#')
      const page = site.find(path)
      if (!site.pages.has(page)) problems.push(`${name}: /docs/${slug} is a page that isn't in the site`)
      else if (anchor && !site.pages.get(page).ids.has(anchor))
        problems.push(`${name}: /docs/${slug} is an anchor that isn't on that page`)
    }
  }
  return { links: links.size, problems }
}

if (import.meta.main) {
  const here = path => fileURLToPath(new URL(path, import.meta.url))
  const [
    table = here('../../app/src/main/java/app/opentv/core/HelpTopic.kt'),
    errors = here('../../docs/ERRORS.md'),
    root = here('../.output/public'),
  ] = process.argv.slice(2)
  const { links, problems } = checkHelp(readFileSync(table, 'utf8'), readFileSync(errors, 'utf8'), root)
  for (const problem of problems) console.error(problem)
  console.log(`Checked ${links} Help links: ${problems.length} problems.`)
  process.exitCode = problems.length ? 1 : 0
}
