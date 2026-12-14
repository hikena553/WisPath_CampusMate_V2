// Java 登录链路端到端冒烟（Playwright）：
// 通过带绞杀代理的 Vite(5174) 打开真实登录页，登录请求命中 Java，后续学生端页面走 Python，
// 验证 Java 签发的 Cookie 能被 Python 接受、页面无 401。
//
// 用法：node scripts/acceptance/java-login-smoke.mjs
import { chromium } from 'playwright'

const BASE = process.env.BASE_URL || 'http://localhost:5174'
const USERNAME = process.env.SMOKE_USER || '2024001'
const PASSWORD = process.env.SMOKE_PASS || '123456'

const apiEvents = []
let failures = 0

function check(name, cond, detail = '') {
  console.log(`${cond ? 'PASS' : 'FAIL'} ${name}${detail ? ' :: ' + detail : ''}`)
  if (!cond) failures++
}

const browser = await chromium.launch({ headless: true })
const context = await browser.newContext({ viewport: { width: 1440, height: 900 } })
// 跳过首次访问的产品引导页（/login 未看过引导会跳 /welcome）
await context.addInitScript(() => {
  try {
    localStorage.setItem('mian02_welcome_seen', '1')
  } catch {}
})
const page = await context.newPage()

page.on('response', async (resp) => {
  const url = resp.url()
  if (!url.includes('/api/')) return
  let server = ''
  try {
    server = resp.headers()['server'] || ''
  } catch {}
  apiEvents.push({ url, status: resp.status(), method: resp.request().method(), server })
})

try {
  await page.goto(`${BASE}/login`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  await page.waitForSelector('input[placeholder="学号 / 工号"]', { timeout: 20000 })
  // 勾选用户协议（页面协议复选框）
  const agree = page.locator('input[type="checkbox"]').first()
  if (await agree.count()) {
    await agree.check({ force: true })
  }
  await page.fill('input[placeholder="学号 / 工号"]', USERNAME)
  await page.fill('input[placeholder="密码"]', PASSWORD)

  const loginRespPromise = page.waitForResponse(
    (r) => r.url().includes('/api/auth/login') && r.request().method() === 'POST',
    { timeout: 20000 },
  )
  await page.click('button[type="submit"].btn-primary')
  const loginResp = await loginRespPromise
  const loginJson = await loginResp.json()
  check('login response 200', loginResp.status() === 200, `status=${loginResp.status()}`)
  check('login reached Java (no uvicorn server header)',
    !(loginResp.headers()['server'] || '').toLowerCase().includes('uvicorn'),
    `server=${loginResp.headers()['server'] || '(none)'} content-type=${loginResp.headers()['content-type']}`)
  check('login payload', !!loginJson.access_token && loginJson.user?.username === USERNAME &&
    loginJson.user?.role === 'student', `role=${loginJson.user?.role}`)

  await page.waitForURL((u) => !u.pathname.startsWith('/login'), { timeout: 20000 })
  await page.waitForTimeout(4000)

  const url = page.url()
  check('redirect to student area', url.includes('/student'), url)

  const cookies = await context.cookies()
  const tokenCookie = cookies.find((c) => c.name === 'campus_token')
  check('campus_token cookie set', !!tokenCookie && tokenCookie.httpOnly, `httpOnly=${tokenCookie?.httpOnly}`)

  const cached = await page.evaluate(() => localStorage.getItem('campus_user'))
  const user = cached ? JSON.parse(cached) : null
  check('localStorage campus_user', user?.username === USERNAME && user?.role === 'student', JSON.stringify(user)?.slice(0, 80))

  // 通过浏览器上下文调用 /api/auth/me：应命中 Java（pilot 前缀），且带 Cookie 成功
  const me = await page.evaluate(async () => {
    const r = await fetch('/api/auth/me', { credentials: 'include' })
    return { status: r.status, body: await r.json().catch(() => null) }
  })
  check('browser /api/auth/me 200', me.status === 200 && me.body?.username === USERNAME,
    `status=${me.status} role=${me.body?.role}`)

  // 统计登录后学生端页面走 Python 的请求是否出现 401
  const afterLogin = apiEvents.filter((e) => !e.url.includes('/api/auth/login') && !e.url.includes('/api/auth/me'))
  const unauthorized = afterLogin.filter((e) => e.status === 401)
  check('no 401 after login on student pages', unauthorized.length === 0,
    `requests=${afterLogin.length} 401=${unauthorized.length}${unauthorized.length ? ' first=' + unauthorized[0].url : ''}`)
  const server5xx = afterLogin.filter((e) => e.status >= 500)
  check('no 5xx after login', server5xx.length === 0, `5xx=${server5xx.length}`)

  const pythonHits = afterLogin.filter((e) => (e.server || '').toLowerCase().includes('uvicorn'))
  check('python fallback serving rest of API', pythonHits.length > 0, `uvicorn responses=${pythonHits.length}`)

  await page.screenshot({ path: 'backend-java/logs/playwright-after-login.png', fullPage: false })
  console.log(`\nAPI events (${apiEvents.length}):`)
  for (const e of apiEvents.slice(0, 25)) {
    console.log(`  ${e.status} ${e.method} ${e.url.replace(BASE, '')} server=${e.server || '-'}`)
  }
} catch (e) {
  console.error('SMOKE ERROR:', e)
  failures++
  try {
    await page.screenshot({ path: 'backend-java/logs/playwright-error.png', fullPage: false })
  } catch {}
} finally {
  await browser.close()
}

console.log(failures === 0 ? '\nALL PASS' : `\n${failures} FAILURE(S)`)
process.exit(failures === 0 ? 0 : 1)
