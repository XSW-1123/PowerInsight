import { chromium } from 'playwright-core'
import { mkdirSync } from 'fs'
import { join } from 'path'

const CHROME = process.env.USERPROFILE + '\\AppData\\Local\\ms-playwright\\chromium-1234\\chrome-win64\\chrome.exe'
const BASE = process.env.BASE || 'http://localhost:5173'
const OUT = join(process.cwd(), 'out', process.argv[2] || 'run')
mkdirSync(OUT, { recursive: true })

const pages = [
  ['/chat', 'chat'],
  ['/dashboard', 'dashboard'],
  ['/twin', 'twin'],
  ['/energy', 'energy'],
  ['/knowledge', 'knowledge'],
  ['/health', 'health'],
  ['/device', 'device'],
  ['/inspection', 'inspection'],
  ['/defect', 'defect'],
  ['/work-order', 'work-order'],
  ['/diagnostics', 'diagnostics'],
  ['/codearts', 'codearts'],
]

const browser = await chromium.launch({ executablePath: CHROME })
const ctx = await browser.newContext({ viewport: { width: 1600, height: 900 }, deviceScaleFactor: 1.5 })
const page = await ctx.newPage()
const errors = []
page.on('console', m => { if (m.type() === 'error') errors.push(m.text().slice(0, 200)) })
page.on('pageerror', e => errors.push(String(e).slice(0, 200)))

// 1. 登录页
await page.goto(BASE + '/login', { waitUntil: 'networkidle' })
await page.waitForTimeout(800)
await page.screenshot({ path: join(OUT, '00-login.png') })

// 2. 一键演示登录
await page.click('text=一键演示进入')
await page.waitForTimeout(2500)

// 3. 数据大屏（独立布局，直接访问）
await page.goto(BASE + '/screen', { waitUntil: 'networkidle' })
await page.waitForTimeout(2500)
await page.screenshot({ path: join(OUT, '01-screen.png') })

// 4. 其余页面
for (const [path, name] of pages) {
  await page.goto(BASE + path, { waitUntil: 'networkidle' }).catch(() => {})
  await page.waitForTimeout(1800)
  await page.screenshot({ path: join(OUT, `${name}.png`) })
}

// 5. 工作台实跑一条指令，捕获流式轨迹与结果
await page.goto(BASE + '/chat', { waitUntil: 'networkidle' }).catch(() => {})
await page.waitForTimeout(1200)
await page.click('textarea')
await page.fill('textarea', '今天用了多少电？碳排放怎么样？')
await page.keyboard.press('Enter')
await page.waitForTimeout(3500)
await page.screenshot({ path: join(OUT, 'chat-running.png') })
await page.waitForTimeout(15000)
await page.screenshot({ path: join(OUT, 'chat-done.png'), fullPage: false })

console.log('CONSOLE_ERRORS:', errors.length)
errors.slice(0, 10).forEach(e => console.log(' -', e))
await browser.close()
console.log('DONE ->', OUT)
