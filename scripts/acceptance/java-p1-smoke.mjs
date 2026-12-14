// P1 端到端冒烟（Playwright）：通过绞杀代理 Vite(5174) 访问真实页面，
// P1 前缀（认证/资料/组织/设置/学生管理/画像/上传下载）命中 Java(8081)，其余仍走 Python(8000)。
//
// 用法：node scripts/acceptance/java-p1-smoke.mjs
import { chromium } from 'playwright'

const BASE = process.env.BASE_URL || 'http://localhost:5174'
let failures = 0

function check(name, cond, detail = '') {
  console.log(`${cond ? 'PASS' : 'FAIL'} ${name}${detail ? ' :: ' + detail : ''}`)
  if (!cond) failures++
}

async function newPage(browser) {
  const context = await browser.newContext({ viewport: { width: 1440, height: 900 } })
  await context.addInitScript(() => {
    try {
      localStorage.setItem('mian02_welcome_seen', '1')
    } catch {}
  })
  const page = await context.newPage()
  const events = []
  page.on('response', (resp) => {
    const url = resp.url()
    if (!url.includes('/api/')) return
    const server = (resp.headers()['server'] || '').toLowerCase()
    events.push({ url: url.replace(BASE, ''), status: resp.status(), method: resp.request().method(), backend: server.includes('uvicorn') ? 'python' : 'java' })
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
  const respPromise = page.waitForResponse((r) => r.url().includes('/api/auth/login') && r.request().method() === 'POST', { timeout: 20000 })
  await page.click('button[type="submit"].btn-primary')
  const resp = await respPromise
  await page.waitForURL((u) => !u.pathname.startsWith('/login'), { timeout: 20000 })
  await page.waitForTimeout(2500)
  return resp
}

const browser = await chromium.launch({ headless: true })
try {
  // ==================== 学生端 ====================
  {
    const { context, page, events } = await newPage(browser)
    const resp = await login(page, '2024001', '123456')
    check('student login via Java', resp.status() === 200 && !(resp.headers()['server'] || '').toLowerCase().includes('uvicorn'),
      `status=${resp.status()} server=${resp.headers()['server'] || '(none)'}`)
    events.length = 0 // 登录页挂载时的匿名 /auth/me 401 属于预期，只统计登录后的请求
    await page.goto(`${BASE}/student`, { waitUntil: 'domcontentloaded', timeout: 30000 })
    await page.waitForTimeout(4000)
    const after = events
    const bad = after.filter((e) => e.status >= 400)
    check('student pages: no 4xx/5xx after login', bad.length === 0,
      `requests=${after.length} bad=${bad.length}${bad.length ? ' first=' + bad[0].method + ' ' + bad[0].url + ' -> ' + bad[0].status : ''}`)
    const javaHits = after.filter((e) => e.backend === 'java')
    check('student pages: P1 requests hit Java', javaHits.length > 0, `java=${javaHits.length} python=${after.length - javaHits.length}`)
    // 关键 P1 接口
    const me = await page.evaluate(async () => {
      const r = await fetch('/api/auth/me', { credentials: 'include' })
      return r.status
    })
    check('browser /api/auth/me via Java', me === 200, `status=${me}`)
    await context.close()
  }

  // ==================== 管理端 ====================
  {
    const { context, page, events } = await newPage(browser)
    const resp = await login(page, 'admin', 'admin123')
    check('admin login via Java', resp.status() === 200 && !(resp.headers()['server'] || '').toLowerCase().includes('uvicorn'),
      `status=${resp.status()}`)
    events.length = 0
    for (const path of ['/admin/students', '/admin/students/9', '/admin/organizations', '/admin/settings']) {
      const before = events.length
      await page.goto(`${BASE}${path}`, { waitUntil: 'domcontentloaded', timeout: 30000 })
      await page.waitForTimeout(3500)
      const pageEvents = events.slice(before)
      const bad = pageEvents.filter((e) => e.status >= 400)
      check(`admin page ${path}: no 4xx/5xx`, bad.length === 0,
        `requests=${pageEvents.length} bad=${bad.length}${bad.length ? ' first=' + bad[0].method + ' ' + bad[0].url + ' -> ' + bad[0].status : ''}`)
      const javaHits = pageEvents.filter((e) => e.backend === 'java')
      check(`admin page ${path}: hits Java`, javaHits.length > 0, `java=${javaHits.length}`)
    }
    const after = events
    const badAll = after.filter((e) => e.status >= 400)
    check('admin flows: no 4xx/5xx overall', badAll.length === 0,
      `total=${after.length}${badAll.length ? ' first=' + badAll[0].method + ' ' + badAll[0].url + ' -> ' + badAll[0].status : ''}`)
    // 设置页关键接口直接校验
    const settingsStatus = await page.evaluate(async () => {
      const r = await fetch('/api/settings', { credentials: 'include', headers: { 'X-Requested-With': 'XMLHttpRequest' } })
      return r.status
    })
    check('browser /api/settings via Java', settingsStatus === 200, `status=${settingsStatus}`)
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
