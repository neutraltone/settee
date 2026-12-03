# Settee's website

The site at <https://settee.netlify.app>: a front page and the docs. It is built with
[Docus](https://docus.dev) and is fully static, so nothing runs on a server.

## Run it

Needs Node 24.15 or newer in the 24 line. `.node-version` has the exact version Netlify uses.

```bash
npm ci
npm run dev       # live reload at http://localhost:3000
npm run build     # the static site, into .output/public
npm run preview   # serves that build at http://localhost:4173, as Netlify does
npm run check     # checks that build's links, images and #anchors
npm run check:codes  # checks the troubleshooting page has every code in docs/ERRORS.md
npm run check:help   # checks every page and anchor the app's Help links to
npm test          # tests for scripts/
npm run screenshots  # copies in the screenshots screenshots.json lists
```

A link to a page that doesn't exist fails the build, and the output names the page it's on. A missing
image or `#anchor` fails `npm run check`. CI's Site job runs the build, the checks and the tests.

On the troubleshooting page each entry's heading starts `### [P12]{#P12}`, which gives it the anchor `#P12`.
The app links to these, so an anchor stays even if the rest of the heading is reworded.

## Where things go

| What | Where |
|---|---|
| Front page | `app/pages/index.vue` |
| Docs pages | `content/docs/` |
| Images | `public/images/<page>/`, written as `/images/<page>/name.webp` |
| Which screenshots to copy in | `screenshots.json` |
| Privacy page | Made from `docs/PRIVACY.md` on every build and never committed here: change it there |
| Colours, type and corners | `app/app.css` and `app/app.config.ts`, from `docs/LOOK.md` |
| Header and footer parts | `app/components/app/`, named after the Docus part each replaces |
| Fonts and Settee's mark | Copied from the app by `scripts/copy-assets.mjs` on every build, never committed here |

Don't restructure Docus's docs layout, so an upgrade stays a version bump. Icons must come from the
`lucide` or `simple-icons` sets, which are bundled. Any other icon isn't drawn, and nothing is ever
fetched from another site.

### Screenshots

`screenshots.json` lists each page's screenshots, and where in the repo each one comes from:

```json
{ "player": { "bar.webp": "docs/screenshots/01-live-tv.png" } }
```

`npm run screenshots` writes `public/images/player/bar.webp`. Commit it, and run it again when that
screen changes, because a build doesn't. Use `.webp`, which is far smaller than PNG. Artwork in a
screenshot needs its credits linked from the page, as the front page does.

### Docs pages

A number at the start of a file or folder name sets its place in the menu and isn't part of its
address: `02.providers/01.xtream.md` is `/docs/providers/xtream`. There's no list of pages to edit.
Each page starts with its title and description:

```md
---
title: Install Settee
description: Put Settee on a Fire TV Stick.
---
```

- Link to another page by its address: `[Xtream](/docs/providers/xtream)`.
- `/docs/providers` itself is a folder, not a page, so nothing links to it.
- A released address never disappears, because installed versions of the app link to it. If a page
  moves, add a redirect to `netlify.toml`.
- Never put in a provider's address, a username, a password or a MAC address, in images too.

## How it deploys

Netlify builds `main` and gives each pull request a preview, following `netlify.toml`. The project's
base directory is `site`. Each production deploy costs credits, so `scripts/netlify-ignore.sh` skips a
build unless `site/` or `docs/PRIVACY.md` has changed since the last one.
