// P3 端到端冒烟（Playwright）：学业域页面经绞杀代理命中 Java。
// 用法：node scripts/acceptance/java-p3-smoke.mjs（需 Vite 5174 + Java 8081）
import { chromium } from 'playwright'

const BASE = process.env.BASE_URL || 'http://localhost:5174'
let failures = 0
function check(name, cond, detail = '') {
  console.log(`${cond ? 'PASS' : 'FAIL'} ${name}${detail ? ' :: ' + detail : ''}`)
  if (!cond) failures++
}

async function openSession(browser) {
  const context = await browser.newContext({ viewport: { width: 1440, height: 900 } })
  await context.addInitScript(() => {
    try { localStorage.setItem('mian02_welcome_seen', '1') } catch {}
  })
  const page = await context.newPage()
  const events = []
  page.on('response', (resp) => {
    const url = resp.url()
    if (!url.includes('/api/')) return
    const server = (resp.headers()['server'] || '').toLowerCase()
    events.push({
      url: url.replace(BASE, ''), status: resp.status(), method: resp.request().method(),
      backend: server.includes('uvicorn') ? 'python' : 'java',
    })
  })
  return { context, page, events }
}

async function login(page, username, password) {
  await page.goto(`${BASE}/login`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  await page.waitForSelector('input[placeholder="学号 / 工号"]', { timeout: 20000 })
  const agree = page.locator('input[type="checkbox"]').first()
  if (await agree.count()) await agree.check({ force: true })
  await page.fill('input[placeholder="学号 / 工号"]', username)
  await page.fill('input[placeholder="密码"]', password)
  const rp = page.waitForResponse((r) => r.url().includes('/api/auth/login') && r.request().method() === 'POST', { timeout: 20000 })
  await page.click('button[type="submit"].btn-primary')
  const resp = await rp
  await page.waitForURL((u) => !u.pathname.startsWith('/login'), { timeout: 20000 })
  await page.waitForTimeout(1500)
  return resp
}

const browser = await chromium.launch({ headless: true })
try {
  // ==================== 管理端 ====================
  {
    const { context, page, events } = await openSession(browser)
    const resp = await login(page, 'admin', 'admin123')
    check('admin login via Java', resp.status() === 200, `status=${resp.status()}`)
    events.length = 0
    const pages = [
      ['/admin/courses', '/api/admin/courses'],
      ['/admin/curriculum', '/api/admin/curriculum'],
      ['/admin/retakes', '/api/admin/retake-intents'],
    ]
    for (const [path, apiPrefix] of pages) {
      const before = events.length
      await page.goto(`${BASE}${path}`, { waitUntil: 'domcontentloaded', timeout: 30000 })
      await page.waitForTimeout(3500)
      const pe = events.slice(before)
      const bad = pe.filter((e) => e.status >= 400)
      check(`admin ${path}: no 4xx/5xx`, bad.length === 0,
        `requests=${pe.length}${bad.length ? ' first=' + bad[0].method + ' ' + bad[0].url + ' -> ' + bad[0].status : ''}`)
      const javaHits = pe.filter((e) => e.backend === 'java' && e.status === 200)
      check(`admin ${path}: hits Java`, javaHits.some((e) => e.url.startsWith(apiPrefix)),
        `java=${javaHits.length} sample=${javaHits[0]?.url || '-'}`)
    }
    await context.close()
  }

  // ==================== 学生端 ====================
  {
    const { context, page, events } = await openSession(browser)
    const resp = await login(page, '2024001', '123456')
    check('student login via Java', resp.status() === 200, `status=${resp.status()}`)
    events.length = 0
    for (const path of ['/student/schedule', '/student/schedule?tab=grades']) {
      const before = events.length
      await page.goto(`${BASE}${path}`, { waitUntil: 'domcontentloaded', timeout: 30000 })
      await page.waitForTimeout(4000)
      const pe = events.slice(before)
      const bad = pe.filter((e) => e.status >= 400)
      check(`student ${path}: no 4xx/5xx`, bad.length === 0,
        `requests=${pe.length}${bad.length ? ' first=' + bad[0].method + ' ' + bad[0].url + ' -> ' + bad[0].status : ''}`)
      const javaHits = pe.filter((e) => e.backend === 'java' && e.status === 200)
      check(`student ${path}: hits Java`, javaHits.some((e) => e.url.startsWith('/api/academic')),
        `java=${javaHits.length} sample=${javaHits[0]?.url || '-'}`)
    }
    // 直连关键接口校验
    const st = await page.evaluate(async () => {
      const r1 = await fetch('/api/academic/course-progress', { credentials: 'include' })
      const r2 = await fetch('/api/academic/curriculum', { credentials: 'include' })
      return { p: r1.status, c: r2.status }
    })
    check('browser academic APIs 200 via Java', st.p === 200 && st.c === 200, JSON.stringify(st))
    await context.close()
  }
} catch (e) {
  console.error('SMOKE ERROR:', e)
  failures++
} finally {
  await browser.close()
}

console.log(failures === 0 ? '\nALL PASS' : `\n${failures} FAILURE(S)`)
process.exit(failures === 0 ? 0 : 1)
