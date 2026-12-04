export default defineNuxtConfig({
  extends: ['docus'],

  // Nuxt UI would otherwise download fonts. Ours are the app's own files (app/app.css).
  ui: { fonts: false },

  site: {
    url: 'https://settee.netlify.app',
    name: 'Settee',
  },

  // These need a server, or describe one to AI agents.
  mcp: { enabled: false },
  docus: { assistant: { enabled: false } },
  agentDiscovery: {
    discovery: { link: false, apiCatalog: false },
    errors: false,
    sitemap: { markdown: false },
    // Docus's defaults tell AI crawlers they may train on the site. Say nothing either way.
    robots: { aiPolicy: false, contentSignal: false },
  },

  // A static preset whatever the host: Nitro would otherwise see Netlify and pick its own. An
  // error while a page is prerendered, such as a link to a page that doesn't exist, fails the
  // build (Docus lets it pass).
  nitro: {
    preset: 'static',
    prerender: {
      failOnError: true,
      crawlLinks: true,
      // Describes the routes of a server there isn't.
      ignore: ['/openapi.json'],
    },
  },

  // Icons come out of the packages at build time. Docus would otherwise fetch them from Iconify.
  icon: {
    provider: 'none',
    fallbackToApi: false,
  },

  // Link preview cards would be drawn in a downloaded font.
  ogImage: { enabled: false },

  // Serve images as they are committed: there is no server to resize them.
  image: { provider: 'none' },

  devtools: { enabled: false },
  telemetry: false,
})
