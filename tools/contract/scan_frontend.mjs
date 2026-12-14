// 扫描 frontend/src 中全部后端调用，输出 contract/frontend-calls.json
// 用法：node tools/contract/scan_frontend.mjs
import { readdirSync, readFileSync, writeFileSync, statSync, mkdirSync } from 'node:fs'
import { join, relative, dirname } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = join(dirname(fileURLToPath(import.meta.url)), '..', '..')
const srcDir = join(root, 'frontend', 'src')
const outFile = join(root, 'contract', 'frontend-calls.json')

const files = []
function walk(dir) {
  for (const name of readdirSync(dir)) {
    const p = join(dir, name)
    const st = statSync(p)
    if (st.isDirectory()) {
      if (name === '__tests__' || name === 'node_modules') continue
      walk(p)
    } else if (/\.(ts|js|vue)$/.test(name)) {
      files.push(p)
    }
  }
}
walk(srcDir)

const calls = []
const uniq = new Map()
const literals = new Map()

function normPath(raw) {
  let p = raw
    .replace(/\$\{[^}]*\}/g, '{p}')
    .replace(/\?.*$/, '')
  if (!p.startsWith('/')) p = '/' + p
  if (!p.startsWith('/api/') && p !== '/api') p = '/api' + p
  return p
}

function add(file, line, kind, method, rawPath) {
  const full = normPath(rawPath.startsWith('/api/') ? rawPath : rawPath)
  const key = method + ' ' + full
  if (!uniq.has(key)) {
    uniq.set(key, { method, path: full, kind, files: [], sample: rawPath, count: 0 })
  }
  const e = uniq.get(key)
  e.count++
  const rel = relative(root, file).replaceAll('\\', '/')
  if (!e.files.includes(rel)) e.files.push(rel)
  calls.push({ file: rel, line, method, path: full, rawPath, kind })
}

function scanQuote(line, startIdx) {
  // line[startIdx] 是引号；返回引号内的内容
  const q = line[startIdx]
  let i = startIdx + 1
  let out = ''
  while (i < line.length) {
    const c = line[i]
    if (c === '\\') { out += line[i + 1] || ''; i += 2; continue }
    if (c === q) break
    out += c
    i++
  }
  return out
}

const requestRe = /\brequest\s*\.\s*(get|post|put|patch|delete|download)\b/g
const fetchRe = /\bfetch\s*\(/g
const realtimeRe = /\b(new\s+WebSocket|new\s+EventSource)\s*\(/g

for (const file of files) {
  const text = readFileSync(file, 'utf8')
  const lines = text.split(/\r?\n/)
  for (let li = 0; li < lines.length; li++) {
    const line = lines[li]
    requestRe.lastIndex = 0
    let m
    while ((m = requestRe.exec(line))) {
      // 找到方法名后的第一个引号
      const paren = line.indexOf('(', m.index + m[0].length)
      if (paren < 0) continue
      let i = paren + 1
      while (i < line.length && (line[i] === ' ' || line[i] === '\t')) i++
      if (line[i] === '<') {
        // 跳过泛型
        let depth = 0
        for (; i < line.length; i++) {
          if (line[i] === '<') depth++
          else if (line[i] === '>') { depth--; if (depth === 0) { i++; break } }
        }
        while (i < line.length && (line[i] === ' ' || line[i] === '\t')) i++
      }
      if (line[i] === "'" || line[i] === '"' || line[i] === '`') {
        const raw = scanQuote(line, i)
        if (raw.startsWith('/')) {
          const method = m[1] === 'download' ? 'GET' : m[1].toUpperCase()
          add(file, li + 1, 'request', method, raw)
        }
      }
    }
    fetchRe.lastIndex = 0
    while ((m = fetchRe.exec(line))) {
      let i = m.index + m[0].length
      while (i < line.length && line[i] === ' ') i++
      if (line[i] === "'" || line[i] === '"' || line[i] === '`') {
        const raw = scanQuote(line, i)
        if (raw.startsWith('/api')) {
          // fetch 的 method 写在后续几行的 options 里
          const ahead = lines.slice(li, li + 6).join('\n')
          const mm = ahead.match(/method\s*:\s*['"](\w+)['"]/)
          add(file, li + 1, 'fetch', mm ? mm[1].toUpperCase() : 'GET', raw)
        }
      }
    }
    // 字符串常量中的 /api 路径（如 STREAM_PATH、WebSocket 地址拼接）
    const litRe = /(['"`])(\/api\/[^'"`]+)\1/g
    let lm
    while ((lm = litRe.exec(line))) {
      const raw = lm[2]
      const full = normPath(raw)
      if (!literals.has(full)) literals.set(full, { path: full, files: [] })
      const e = literals.get(full)
      const rel = relative(root, file).replaceAll('\\', '/')
      if (!e.files.includes(rel)) e.files.push(rel)
    }
    realtimeRe.lastIndex = 0
    while ((m = realtimeRe.exec(line))) {
      const q = line.indexOf('`', m.index)
      const q2 = line.indexOf("'", m.index)
      const q3 = line.indexOf('"', m.index)
      const starts = [q, q2, q3].filter((x) => x >= 0)
      if (!starts.length) continue
      const raw = scanQuote(line, Math.min(...starts))
      const idx = raw.indexOf('/api/')
      if (idx >= 0) add(file, li + 1, m[1].includes('WebSocket') ? 'ws' : 'sse', 'WS', raw.slice(idx))
    }
  }
}

const list = [...uniq.values()].sort((a, b) => b.count - a.count || a.path.localeCompare(b.path))
const payload = {
  generated_by: 'tools/contract/scan_frontend.mjs',
  files_scanned: files.length,
  unique: list.length,
  call_sites: calls.length,
  calls: list,
  raw_calls: calls,
  literals: [...literals.values()].sort((a, b) => a.path.localeCompare(b.path)),
}
mkdirSync(dirname(outFile), { recursive: true })
writeFileSync(outFile, JSON.stringify(payload, null, 1), 'utf8')
console.log(`files=${files.length} unique=${list.length} call_sites=${calls.length}`)
console.log('written', outFile)
