import assert from 'node:assert/strict'
import { test } from 'node:test'
import { checkErrorCodes, codesIn } from './check-error-codes.mjs'

const errors = `Such as \`P12\`.

| Letter | Area |
|---|---|
| P | Playing, as P9 |

| Trigger | Code | String key |
|---|---|---|
| HTTP 403, unlike P7 | P1 | \`a\` |
| As the rows above | P1, C10 | \`b\` |
| A plain line | none | \`c\` |
`

test('only the Code column counts', () => {
  assert.deepEqual([...codesIn(errors)], ['P1', 'C10'])
})

test('a code with no anchor is a problem', () => {
  assert.deepEqual(checkErrorCodes(errors, '<span id="P1">P1</span>').problems,
    ['C10 is in docs/ERRORS.md but has no entry on the troubleshooting page'])
})

test('an entry for a code that isn\'t listed is a problem', () => {
  assert.deepEqual(checkErrorCodes(errors, '<i id="P1"></i><i id="C10"></i><i id="P2"></i>').problems,
    ['P2 has a troubleshooting entry but isn\'t in docs/ERRORS.md'])
})

test('anchors are case-sensitive, and nothing is wrong when they match', () => {
  assert.equal(checkErrorCodes(errors, '<i id="p1"></i><i id="C10"></i>').problems.length, 1)
  assert.deepEqual(checkErrorCodes(errors, '<i id="P1"></i><i class="x" id="C10"></i>').problems, [])
})
