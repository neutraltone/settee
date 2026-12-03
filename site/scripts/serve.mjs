// Serves the built site at http://localhost:4173 (or PORT) as Netlify does: /docs/x is docs/x.html
// or docs/x/index.html, and anything missing gets 404.html with a 404 status.
import { createReadStream, statSync } from 'node:fs'
import { createServer } from 'node:http'
import { extname, join, normalize } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = fileURLToPath(new URL('../.output/public', import.meta.url))
const port = Number(process.env.PORT) || 4173
const types = {
  '.css': 'text/css',
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript',
  '.json': 'application/json',
  '.md': 'text/plain; charset=utf-8',
  '.png': 'image/png',
  '.svg': 'image/svg+xml',
  '.ttf': 'font/ttf',
  '.txt': 'text/plain; charset=utf-8',
  '.wasm': 'application/wasm',
  '.webp': 'image/webp',
  '.xml': 'application/xml',
}

const isFile = path => statSync(path, { throwIfNoEntry: false })?.isFile()

createServer((request, response) => {
  let path
  try {
    path = normalize(decodeURIComponent(new URL(request.url, 'http://localhost').pathname))
  }
  catch {
    response.writeHead(400).end()
    return
  }
  const base = join(root, path)
  const found = [base, `${base.replace(/\/$/, '')}.html`, join(base, 'index.html')].find(isFile)
  const file = found ?? join(root, '404.html')
  response.writeHead(found ? 200 : 404, { 'content-type': types[extname(file)] ?? 'application/octet-stream' })
  createReadStream(file).pipe(response)
}).listen(port, '127.0.0.1', () => console.log(`http://localhost:${port}`))
