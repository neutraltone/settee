export default defineAppConfig({
  docus: {
    locale: 'en',
    colorMode: 'dark',
    shortcuts: { toggleColorMode: '' },
  },
  header: {
    title: 'Settee',
    logo: { favicon: '/brand/settee-icon.svg' },
  },
  seo: {
    titleTemplate: '%s - Settee',
    title: 'Settee',
    description: 'An IPTV player for Android TV, Fire TV, phones and tablets.',
  },
  // Set here rather than read from the checkout, so a build on Netlify or in a worktree gives the
  // same "Edit this page" link.
  github: {
    owner: 'neutraltone',
    name: 'settee',
    url: 'https://github.com/neutraltone/settee',
    branch: 'main',
    rootDir: 'site',
  },
  ui: {
    // Palettes defined in app.css. Recording red is for recording only, so nothing here is red.
    colors: {
      primary: 'coral',
      secondary: 'coral',
      success: 'coral',
      info: 'coral',
      warning: 'amber',
      error: 'amber',
      neutral: 'settee',
    },
    button: { slots: { base: 'rounded-full' } },
    pageHeader: { slots: { title: 'font-normal' } },
    prose: {
      h1: { slots: { base: 'font-normal' } },
      h2: { slots: { base: 'font-normal' } },
      h3: { slots: { base: 'font-normal' } },
    },
  },
})
