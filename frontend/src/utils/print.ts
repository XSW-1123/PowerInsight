/**
 * 统一打印：把指定 HTML 片段写入隐藏 iframe 并打印。
 *
 * 用途：两票票面、月度运行分析报告等需要「可打印、可签字、可归档」的正式文书。
 * 采用 iframe（而非 window.open）避免被浏览器弹窗拦截，打印样式与页面隔离。
 */
export function printHtml(title: string, bodyHtml: string, subtitle = '') {
  const iframe = document.createElement('iframe')
  iframe.style.position = 'fixed'
  iframe.style.right = '0'
  iframe.style.bottom = '0'
  iframe.style.width = '0'
  iframe.style.height = '0'
  iframe.style.border = '0'
  document.body.appendChild(iframe)

  const doc = iframe.contentDocument
  if (!doc) {
    document.body.removeChild(iframe)
    return
  }
  doc.open()
  doc.write(`<!DOCTYPE html><html lang="zh-CN"><head><meta charset="utf-8" />
<title>${escapeHtml(title)}</title>
<style>
  @page { size: A4; margin: 14mm 12mm; }
  * { box-sizing: border-box; }
  body { font-family: "Songti SC", "SimSun", "Microsoft YaHei", serif; color: #111; font-size: 12.5px; line-height: 1.7; }
  h1 { font-size: 19px; text-align: center; letter-spacing: 4px; margin: 0 0 2px; font-weight: 700; }
  .sub { text-align: center; color: #555; font-size: 11.5px; margin-bottom: 10px; }
  .meta { display: flex; justify-content: space-between; font-size: 11.5px; color: #333;
          border-bottom: 1.5px solid #222; padding-bottom: 6px; margin-bottom: 10px; }
  table { width: 100%; border-collapse: collapse; margin-bottom: 10px; }
  th, td { border: 1px solid #333; padding: 5px 7px; font-size: 11.5px; vertical-align: top; }
  th { background: #f2f2f2; font-weight: 600; text-align: left; }
  .section { font-size: 13px; font-weight: 700; margin: 12px 0 6px; }
  .steps td:first-child { width: 40px; text-align: center; }
  .sign { display: grid; grid-template-columns: repeat(2, 1fr); gap: 10px 24px; margin-top: 26px; }
  .sign div { border-bottom: 1px solid #222; padding-bottom: 22px; font-size: 12px; color: #333; }
  .foot { margin-top: 22px; font-size: 10.5px; color: #777; text-align: right; }
  .pass { color: #0a7d32; }
  .fail { color: #c0392b; }
  @media print { .no-print { display: none; } }
</style></head><body>${bodyHtml}
${subtitle ? `<div class="foot">${escapeHtml(subtitle)}</div>` : ''}
</body></html>`)
  doc.close()

  const cleanup = () => {
    try { document.body.removeChild(iframe) } catch { /* 已移除 */ }
  }
  iframe.onload = () => {
    try {
      iframe.contentWindow?.focus()
      iframe.contentWindow?.print()
    } finally {
      setTimeout(cleanup, 800)
    }
  }
}

export function escapeHtml(s: unknown): string {
  return String(s ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;')
}