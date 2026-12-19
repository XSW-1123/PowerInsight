import { chromium } from 'playwright-core'
import { writeFileSync } from 'fs'
const CHROME = process.env.USERPROFILE + '\\AppData\\Local\\ms-playwright\\chromium-1234\\chrome-win64\\chrome.exe'
const out = {}
const b = await chromium.launch({ executablePath: CHROME })
const p = await b.newPage({ viewport: { width: 1600, height: 900 } })
await p.goto('http://localhost:5173/login', { waitUntil: 'networkidle' })
await p.click('text=一键演示进入'); await p.waitForTimeout(2000)

// 数字孪生：动环条 + 联动策略
await p.goto('http://localhost:5173/twin', { waitUntil: 'networkidle' }); await p.waitForTimeout(2500)
out.envStrips = await p.locator('.env-strip').allInnerTexts()
out.linkCards = await p.locator('.link-card').allInnerTexts()
out.linkLogRows = (await p.locator('.link-log__row').allInnerTexts()).slice(0, 3)

// 知识库：统计 + 检索
await p.goto('http://localhost:5173/knowledge', { waitUntil: 'networkidle' }); await p.waitForTimeout(1500)
out.kbStats = await p.locator('.kb-stats').innerText()
await p.fill('.kb-search input', '接地刀闸位置异常怎么处理')
await p.click('.kb-search button')
await p.waitForTimeout(2500)
out.kbResults = await p.locator('.kb-item__title').allInnerTexts()
out.kbFirstContent = (await p.locator('.kb-item__content').first().innerText().catch(() => '')).slice(0, 120)
await b.close()
writeFileSync('probe.json', JSON.stringify(out, null, 2))
console.log('PROBE_DONE')
