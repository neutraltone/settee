// Runs only while pages are prerendered. Docus links each page to a Markdown copy at <page>.md,
// which only its server can answer, so the link would lead nowhere on a static site.
export default defineNitroPlugin((nitro) => {
  nitro.hooks.hook('render:html', (html) => {
    html.head = html.head.map(part => part.replace(/<link [^>]*type="text\/markdown"[^>]*>\n?/g, ''))
  })
})
