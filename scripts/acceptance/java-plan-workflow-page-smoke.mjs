// 个人计划改版页面冒烟（Playwright）：排版 / 平台搜索与内置弹窗 / 工作流画布。
// 用法：BASE_URL=http://localhost:5173 node scripts/acceptance/java-plan-workflow-page-smoke.mjs
import { chromium } from 'playwright'
import { existsSync, mkdirSync } from 'node:fs'

const BASE = process.env.BASE_URL || 'http://localhost:5173'
const SHOT_DIR = 'logs/plan-workflow-page-smoke'
mkdirSync(SHOT_DIR, { recursive: true })

let failures = 0
function check(name, cond, detail = '') {
  console.log(`${cond ? 'PASS' : 'FAIL'} ${name}${detail ? ' :: ' + detail : ''}`)
  if (!cond) failures++
}

async function login(page, username, password) {
  await page.goto(`${BASE}/login`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  await page.waitForSelector('input[placeholder="学号 / 工号"]', { timeout: 20000 })
  const agree = page.locator('input[type="checkbox"]').first()
  if (await agree.count()) await agree.check({ force: true })
  await page.fill('input[placeholder="学号 / 工号"]', username)
  await page.fill('input[placeholder="密码"]', password)
  const resp = page.waitForResponse((r) => r.url().includes('/api/auth/login') && r.request().method() === 'POST', { timeout: 20000 })
  await page.click('button[type="submit"].btn-primary')
  const r = await resp
  check(`login ${username} -> 200`, r.status() === 200, `status=${r.status()}`)
  await page.waitForURL((u) => !u.pathname.startsWith('/login'), { timeout: 20000 })
  await page.waitForTimeout(1000)
}

const exeCandidates = [
  process.env.CHROME_PATH,
  'C:/Users/29199/AppData/Local/ms-playwright/chromium-1223/chrome-win64/chrome.exe',
  'C:/Program Files/Google/Chrome/Application/chrome.exe',
  'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',
].filter(Boolean)
const executablePath = exeCandidates.find((p) => existsSync(p))
const browser = await chromium.launch({ headless: true, ...(executablePath ? { executablePath } : {}) })

const ctx = await browser.newContext({ viewport: { width: 1440, height: 960 } })
await ctx.addInitScript(() => { try { localStorage.setItem('mian02_welcome_seen', '1') } catch {} })
const page = await ctx.newPage()
const errors = []
const bad = []
page.on('console', (m) => { if (m.type() === 'error') errors.push(m.text()) })
page.on('pageerror', (e) => errors.push(String(e)))
page.on('response', (r) => {
  if (r.url().includes('/api/') && r.status() >= 400 && !r.url().includes('/api/auth/me')) {
    bad.push(`${r.status()} ${r.request().method()} ${r.url()}`)
  }
})

try {
  await login(page, '2024001', '123456')
  errors.length = 0; bad.length = 0

  // 进入个人计划（学业中心 tab=plan）
  await page.goto(`${BASE}/student/schedule?tab=plan`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  await page.waitForSelector('.plan-page', { timeout: 20000 })
  await page.waitForTimeout(1500)

  // ---------- 0) 一级入口：工作流画布在首屏可见，无需滚动到卡片深处 ----------
  const barBox = await page.locator('.plan-view-bar').boundingBox()
  check('工作流画布一级切换栏首屏可见', !!barBox && barBox.y < 960, `y=${barBox && Math.round(barBox.y)}`)
  check('一级切换栏含「工作流画布」按钮', await page.locator('.plan-view-bar .plan-view-switch button', { hasText: '工作流画布' }).count() > 0)

  // ---------- 1) 排版：两列容器不重叠 ----------
  const mainBox = await page.locator('.plan-main-col').boundingBox()
  const sideBox = await page.locator('.plan-side-col').boundingBox()
  check('桌面两列容器均存在', !!mainBox && !!sideBox)
  if (mainBox && sideBox) {
    check('两列水平不重叠', mainBox.x + mainBox.width <= sideBox.x + 4,
      `main.end=${Math.round(mainBox.x + mainBox.width)} side.x=${Math.round(sideBox.x)}`)
    check('外部学习平台在侧列', !!sideBox && await page.locator('.plan-side-col .pc').count() > 0)
  }
  const overflow = await page.evaluate(() => document.documentElement.scrollWidth > window.innerWidth + 2)
  check('桌面无横向溢出', !overflow)
  await page.screenshot({ path: `${SHOT_DIR}/01-layout.png`, fullPage: false })

  // ---------- 2) 外部平台：搜索 + 内置弹窗 + 登录辅助 ----------
  const search = page.locator('.plan-side-col .pc-search input')
  check('平台搜索框存在', await search.count() > 0)
  await search.fill('力扣')
  await page.waitForTimeout(300)
  const hit = await page.locator('.plan-side-col .pc-item').allInnerTexts()
  check('搜索「力扣」命中平台', hit.some(t => t.includes('力扣')), hit.join('|'))
  await search.fill('')
  await page.waitForTimeout(200)
  // 打开内置弹窗
  await page.locator('.plan-side-col .pc-item').first().click()
  await page.waitForSelector('.ped-dialog', { timeout: 10000 })
  check('平台内置弹窗打开', await page.locator('.ped-dialog').isVisible())
  const iframeCount = await page.locator('.ped-dialog iframe').count()
  const brokenCount = await page.locator('.ped-dialog .ped-broken').count()
  check('弹窗含 iframe 或降级提示', iframeCount > 0 || brokenCount > 0, `iframe=${iframeCount} broken=${brokenCount}`)
  const toggle = page.locator('.ped-dialog .ped-login-toggle input')
  check('登录信息辅助开关存在', await toggle.count() > 0)
  await toggle.check({ force: true })
  await page.waitForTimeout(200)
  check('勾选后展示本系统身份信息', await page.locator('.ped-dialog .ped-identity-fields .ped-field').count() > 0)
  await page.screenshot({ path: `${SHOT_DIR}/02-platform-dialog.png`, fullPage: false })
  await page.locator('.ped-dialog .el-dialog__headerbtn').click()
  await page.waitForTimeout(300)

  // ---------- 3) 工作流：卡片网格 + 分页（借鉴资讯/社区布局） ----------
  await page.locator('.plan-view-switch button', { hasText: '工作流画布' }).click()
  await page.waitForSelector('.wf', { timeout: 15000 })
  await page.waitForTimeout(1200)
  const wfResp = bad.filter(x => x.includes('/api/plan/workflow'))
  check('工作流接口无 4xx/5xx', wfResp.length === 0, wfResp.join(';'))
  check('最终工作节点横幅存在', await page.locator('.wf-root').count() > 0)
  const nodeCount = await page.locator('.wf-node.wf-task').count()
  check('卡片网格子任务渲染', nodeCount > 0, `cards=${nodeCount}`)
  check('卡片网格为多列布局', await page.evaluate(() => {
    const g = document.querySelector('.wf-grid')
    return !!g && getComputedStyle(g).gridTemplateColumns.split(' ').length >= 2
  }))
  check('分类 tabs 存在', await page.locator('.wf-tab').count() >= 4)
  check('分页条存在', await page.locator('.wf-pager').count() > 0)
  check('右侧栏概览存在', await page.locator('.wf-side').count() > 0)
  // 切换到多任务计划（15 子任务），验证真实分页翻页
  const pick = page.locator('.wf-plan-pick .el-select')
  if (await pick.count() > 0) {
    await pick.click()
    await page.waitForTimeout(200)
    const opts = page.locator('.el-select-dropdown__item')
    const optTexts = await opts.allInnerTexts()
    const multiIdx = optTexts.findIndex(t => t.includes('进阶') || t.includes('六级'))
    check('工作流计划选择器含多任务计划', multiIdx >= 0, optTexts.join('|'))
    if (multiIdx >= 0) {
      await opts.nth(multiIdx).click()
      await page.waitForTimeout(800)
      const pagerInfo = await page.locator('.wf-pager-info').innerText()
      check('多任务计划触发多页分页', /第 1\/[2-9]/.test(pagerInfo), pagerInfo)
      const page2 = page.locator('.wf-pager-num', { hasText: /^2$/ })
      if (await page2.count() > 0) {
        await page2.click()
        await page.waitForTimeout(300)
        check('翻到第 2 页生效', (await page.locator('.wf-pager-info').innerText()).includes('第 2/'))
      }
      // 切回第一个计划，保证后续断言基于默认计划
      const firstIdx = optTexts.findIndex(t => t.includes('学习计划'))
      if (firstIdx >= 0) {
        await pick.click(); await page.waitForTimeout(200)
        await page.locator('.el-select-dropdown__item').nth(firstIdx).click()
        await page.waitForTimeout(600)
      }
    }
  }
  check('统计条含节点/关系/待完成', (await page.locator('.wf-stat').innerText()).includes('节点'))
  check('总体进度条存在', await page.locator('.wf-progress').count() > 0)
  await page.screenshot({ path: `${SHOT_DIR}/04-workflow.png`, fullPage: false })

  // 分类筛选：切到「已完成」
  await page.locator('.wf-tab', { hasText: '已完成' }).click()
  await page.waitForTimeout(200)
  check('分类筛选生效（已完成）', await page.locator('.wf-tab.is-active').innerText().then(t => t.includes('已完成')))
  await page.locator('.wf-tab', { hasText: '全部' }).click()
  await page.waitForTimeout(200)

  // 悬停点亮：hover 卡片后应有 is-hot / is-dim
  if (nodeCount > 0) {
    await page.locator('.wf-node.wf-task').first().hover()
    await page.waitForTimeout(200)
    check('悬停点亮关联节点', await page.locator('.wf-node.is-hot').count() > 0)

    // 点击卡片 -> 节点详情弹窗
    await page.locator('.wf-node.wf-task').first().click()
    await page.waitForSelector('.wnd', { timeout: 10000 })
    check('点击节点弹出任务详情', await page.locator('.wnd').isVisible())
    check('详情含推荐学习平台', await page.locator('.wnd-plat').count() > 0)
    check('详情含加入打卡按钮', (await page.locator('.wnd-actions').innerText()).includes('打卡'))
    await page.screenshot({ path: `${SHOT_DIR}/03-workflow-node.png`, fullPage: false })
    // 点击推荐平台 -> 切到内置弹窗
    await page.locator('.wnd-plat').first().click()
    await page.waitForTimeout(500)
    check('节点推荐平台可打开内置弹窗', await page.locator('.ped-dialog').count() > 0)
    await page.locator('.ped-dialog .el-dialog__headerbtn').click()
    await page.waitForTimeout(300)
  }

  // ---------- 4) 关系画布视图切换（保留自由拖拽画布） ----------
  await page.locator('.wf-view-toggle button', { hasText: '关系画布' }).click()
  await page.waitForSelector('.wf-viewport', { timeout: 10000 })
  await page.waitForTimeout(400)
  check('可切换到关系画布', await page.locator('.wf-viewport').isVisible())
  check('关系画布连线渲染', await page.locator('.wf-link').count() > 0)
  await page.screenshot({ path: `${SHOT_DIR}/05-relation-canvas.png`, fullPage: false })
  await page.locator('.wf-view-toggle button', { hasText: '卡片网格' }).click()
  await page.waitForTimeout(300)

  check('无 JS 运行时错误', errors.length === 0, errors.slice(0, 3).join(' | '))
  check('无 API 4xx/5xx', bad.length === 0, bad.slice(0, 3).join(' | '))
} catch (e) {
  check('冒烟执行未抛异常', false, String(e))
} finally {
  await browser.close()
}
console.log(`\n=== 页面冒烟完成，失败 ${failures} 项 ===`)
process.exit(failures ? 1 : 0)
