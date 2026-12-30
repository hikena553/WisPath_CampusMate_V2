// 交流社区预热体验页面冒烟（Playwright）：
// 登录 → 进入 /student/community → 列表卡片直接有摘要与封面 → 点进详情摘要秒开（无骨架屏等待）。
//
// 用法：BASE_URL=http://localhost:5173 node scripts/acceptance/java-community-warmup-page-smoke.mjs
import { chromium } from 'playwright'
import { existsSync } from 'node:fs'

const BASE = process.env.BASE_URL || 'http://localhost:5173'
let failures = 0
function check(name, cond, detail = '') {
  console.log(`${cond ? 'PASS' : 'FAIL'} ${name}${detail ? ' :: ' + detail : ''}`)
  if (!cond) failures++
}

const exeCandidates = [
  process.env.CHROME_PATH,
  'C:/Users/29199/AppData/Local/ms-playwright/chromium-1223/chrome-win64/chrome.exe',
  'C:/Program Files/Google/Chrome/Application/chrome.exe',
].filter(Boolean)
const executablePath = exeCandidates.find((p) => existsSync(p))
const browser = await chromium.launch({ headless: true, ...(executablePath ? { executablePath } : {}) })

try {
  const ctx = await browser.newContext({ viewport: { width: 1440, height: 960 } })
  await ctx.addInitScript(() => { try { localStorage.setItem('mian02_welcome_seen', '1') } catch {} })
  const page = await ctx.newPage()
  const errors = []
  // 登录前 /api/auth/me 的未登录态探测会产生一次预期 401，登录后再开始收集报错
  const watchErrors = () => {
    page.on('console', (m) => { if (m.type() === 'error') errors.push(m.text()) })
    page.on('pageerror', (e) => errors.push(String(e)))
  }

  // 登录
  await page.goto(`${BASE}/login`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  await page.waitForSelector('input[placeholder="学号 / 工号"]', { timeout: 20000 })
  const agree = page.locator('input[type="checkbox"]').first()
  if (await agree.count()) await agree.check({ force: true })
  await page.fill('input[placeholder="学号 / 工号"]', '2024001')
  await page.fill('input[placeholder="密码"]', '123456')
  const loginResp = page.waitForResponse((r) => r.url().includes('/api/auth/login') && r.request().method() === 'POST', { timeout: 20000 })
  await page.click('button[type="submit"].btn-primary')
  await loginResp
  await page.waitForURL((u) => !u.pathname.startsWith('/login'), { timeout: 20000 })
  watchErrors()

  // 进入独立交流社区页
  await page.goto(`${BASE}/student/community`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  await page.waitForSelector('.wf-card', { timeout: 20000 })
  await page.waitForTimeout(600)

  const cards = await page.locator('.wf-card').count()
  const summaries = await page.locator('.wf-summary').count()
  const covers = await page.locator('.wf-cover img').count()
  check('列表卡片渲染', cards > 0, `cards=${cards}`)
  check('列表直接展示摘要（无需点进详情）', summaries > 0, `summaries=${summaries}/${cards}`)
  check('列表直接展示封面图', covers > 0, `covers=${covers}/${cards}`)

  // 点开第一条带摘要的卡片，详情摘要应秒开（无骨架屏）
  const firstCard = page.locator('.wf-card').first()
  await firstCard.click()
  await page.waitForSelector('.pdp-summary-text', { timeout: 8000 })
  const summaryText = (await page.locator('.pdp-summary-text').first().innerText()).trim()
  const loadingSkeleton = await page.locator('.pdp-summary-loading').count()
  check('详情摘要秒开（无骨架屏等待）', summaryText.length > 8 && loadingSkeleton === 0,
        `len=${summaryText.length} skeleton=${loadingSkeleton}`)

  check('无控制台报错', errors.length === 0, errors.slice(0, 3).join(' | '))
  console.log(`\n==== 社区预热页面冒烟：${failures === 0 ? 'ALL PASS' : failures + ' FAILED'} ====`)
} finally {
  await browser.close()
}
process.exit(failures ? 1 : 0)
