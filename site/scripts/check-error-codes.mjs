// Checks that every error code in docs/ERRORS.md has its anchor on the built troubleshooting page, and
// that the page has no entry for a code that isn't there. The app's Help links to these anchors.
//
//   node scripts/check-error-codes.mjs
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'

// The codes in the Code column of every table in docs/ERRORS.md.
export function codesIn(markdown) {
  const codes = new Set()
  let column
  let inTable = false
  for (const line of markdown.split('\n')) {
    if (!line.startsWith('|')) {
      inTable = false
      continue
    }
    const cells = line.split('|').map(cell => cell.trim())
    if (!inTable) {
      inTable = true
      column = cells.indexOf('Code')
    }
    else if (column >= 0) {
      for (const [code] of (cells[column] ?? '').matchAll(/[A-Z]\d+/g)) codes.add(code)
    }
  }
  return codes
}

export function checkErrorCodes(markdown, html) {
  const codes = codesIn(markdown)
  const anchors = new Set([...html.matchAll(/\sid="([A-Z]\d+)"/g)].map(([, id]) => id))
  const problems = [
    ...[...codes].filter(code => !anchors.has(code))
      .map(code => `${code} is in docs/ERRORS.md but has no entry on the troubleshooting page`),
    ...[...anchors].filter(code => !codes.has(code))
      .map(code => `${code} has a troubleshooting entry but isn't in docs/ERRORS.md`),
  ]
  return { codes: codes.size, problems }
}

if (import.meta.main) {
  const read = path => readFileSync(fileURLToPath(new URL(path, import.meta.url)), 'utf8')
  const { codes, problems } = checkErrorCodes(
    read('../../docs/ERRORS.md'),
    read('../.output/public/docs/troubleshooting.html'),
  )
  for (const problem of problems) console.error(problem)
  if (!codes) console.error('docs/ERRORS.md has no codes. Has its Code column gone?')
  else console.log(`Checked ${codes} error codes: ${problems.length} problems.`)
  process.exitCode = problems.length || !codes ? 1 : 0
}
