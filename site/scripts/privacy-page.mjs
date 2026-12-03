// The docs page made from docs/PRIVACY.md, the text's only source. Docus draws a page's title from
// its front matter, so the heading moves there.
const heading = /^# Privacy\r?\n\s*/
const description = 'What Settee stores, who your device talks to, and what a report holds.'

export const privacyPage = (markdown) => {
  if (!heading.test(markdown)) throw new Error('docs/PRIVACY.md no longer starts with "# Privacy"')
  return `---\ntitle: Privacy\ndescription: ${description}\n---\n\n${markdown.replace(heading, '')}`
}
