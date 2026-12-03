import assert from 'node:assert/strict'
import { test } from 'node:test'
import { privacyPage } from './privacy-page.mjs'

test('the title moves to the front matter and the text is left as it is', () => {
  const page = privacyPage('# Privacy\n\nCollects nothing: see [reports](#reports).\n\n## Reports\n\nText.\n')
  assert.match(page, /^---\ntitle: Privacy\ndescription: .+\n---\n\nCollects nothing: see \[reports\]\(#reports\)\.\n\n## Reports\n\nText\.\n$/)
})

test('fails on a file that does not start with its title', () => {
  assert.throws(() => privacyPage('Collects nothing.\n'), /PRIVACY\.md/)
})
