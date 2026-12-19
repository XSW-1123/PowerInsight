<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { dashboardApi } from '../api'
import PageHeader from '../components/PageHeader.vue'
import { escapeHtml, printHtml } from '../utils/print'

const loading = ref(false)
const month = ref('')
const report = ref<Record<string, any> | null>(null)
const evaluation = ref<Record<string, any> | null>(null)

const LEVEL_LABEL: Record<string, string> = {
  NORMAL: '正常', ATTENTION: '注意', ABNORMAL: '异常', SERIOUS: '严重'
}

function levelTone(lv: string) {
  return lv === 'NORMAL' ? 'is-success' : lv === 'ATTENTION' ? 'is-warning'
    : lv === 'ABNORMAL' ? 'is-danger' : 'is-danger'
}

async function load() {
  loading.value = true
  try {
    const [r, e] = await Promise.all([
      dashboardApi.monthlyReport(month.value || undefined),
      dashboardApi.stateEvaluation()
    ])
    report.value = r
    evaluation.value = e
  } catch (err: any) {
    ElMessage.error(err?.message || '报表加载失败')
  } finally {
    loading.value = false
  }
}

function levelCount(lv: string) {
  return evaluation.value?.levelCount?.[lv] ?? 0
}

/** 月度运行分析报告打印（可签字归档的正式月报）。 */
function printReport() {
  if (!report.value) return
  const r = report.value
  const rows: Array<[string, string | number]> = [
    ['巡检完成率', `${r.taskCompletionRate}%（计划 ${r.tasksPlanned} / 完成 ${r.tasksFinished}）`],
    ['新增缺陷', `${r.defectsNew} 条（上月 ${r.defectsNewPrevMonth} 条）`],
    ['缺陷闭环', `${r.defectsClosed} 条`],
    ['消缺 SLA 达标率', `${r.slaMetRate}%（达标 ${r.slaMetCount} / 闭环 ${r.defectsClosed}）`],
    ['工单平均处置时长', `${r.avgHandleHours} 小时（新增 ${r.ordersNew} / 闭环 ${r.ordersClosed}）`],
    ['两票执行', `${r.ticketsNew} 张（终结 ${r.ticketsFinished} 张，合格率 ${r.ticketQualifiedRate}%）`],
    ['设备状态评价', `正常 ${levelCount('NORMAL')} / 注意 ${levelCount('ATTENTION')} / 异常 ${levelCount('ABNORMAL')} / 严重 ${levelCount('SERIOUS')}`]
  ]
  const html = `
    <h1>校园配电房运行分析月报</h1>
    <div class="sub">${escapeHtml(r.month)} · 依据变配电运维规程「每月运行分析」要求编制</div>
    <table>
      <tr><th style="width:160px">指标</th><th>本月情况</th></tr>
      ${rows.map(([k, v]) => `<tr><th>${escapeHtml(k)}</th><td>${escapeHtml(v)}</td></tr>`).join('')}
    </table>
    <div class="section">下月工作建议</div>
    <ol>${(r.suggestions || []).map((s: string) => `<li>${escapeHtml(s)}</li>`).join('')}</ol>
    <div class="sign">
      <div>编制人：</div><div>审核人：</div>
    </div>
    <div class="foot">生成时间：${escapeHtml(new Date().toLocaleString('zh-CN'))}</div>`
  printHtml(`运行分析月报 ${r.month}`, html)
}

onMounted(load)
</script>

<template>
  <div class="page">
    <PageHeader title="运行分析月报" desc="对齐运维规程「每月运行分析」：巡视/缺陷/SLA/工单/两票/状态评价聚合">
      <el-date-picker v-model="month" type="month" placeholder="选择月份" value-format="YYYY-MM"
                      style="width:140px;margin-right:8px" @change="load" />
      <el-button type="primary" @click="load">生成报表</el-button>
      <el-button @click="printReport">打印 / 导出</el-button>
    </PageHeader>

    <template v-if="report">
      <section class="panel">
        <div class="report-title">
          <span class="report-month">{{ report.month }}</span>
          <span class="text-subtle">校园配电房运行分析月报 · 生成于 {{ report.generatedAt }}</span>
        </div>
        <div class="metric-grid">
          <div class="metric">
            <div class="metric__label">巡检完成率</div>
            <div class="metric__value">{{ report.taskCompletionRate }}<span class="metric__unit">%</span></div>
            <div class="metric__sub">计划 {{ report.tasksPlanned }} / 完成 {{ report.tasksFinished }}</div>
          </div>
          <div class="metric">
            <div class="metric__label">新增缺陷</div>
            <div class="metric__value">{{ report.defectsNew }}</div>
            <div class="metric__sub">上月 {{ report.defectsNewPrevMonth }} · 本月闭环 {{ report.defectsClosed }}</div>
          </div>
          <div class="metric">
            <div class="metric__label">消缺 SLA 达标率</div>
            <div class="metric__value">{{ report.slaMetRate }}<span class="metric__unit">%</span></div>
            <div class="metric__sub">达标 {{ report.slaMetCount }} / 闭环 {{ report.defectsClosed }}</div>
          </div>
          <div class="metric">
            <div class="metric__label">工单平均处置</div>
            <div class="metric__value">{{ report.avgHandleHours }}<span class="metric__unit">h</span></div>
            <div class="metric__sub">新增 {{ report.ordersNew }} / 闭环 {{ report.ordersClosed }}</div>
          </div>
          <div class="metric">
            <div class="metric__label">两票执行</div>
            <div class="metric__value">{{ report.ticketsNew }}</div>
            <div class="metric__sub">终结 {{ report.ticketsFinished }} · 合格率 {{ report.ticketQualifiedRate }}%</div>
          </div>
        </div>
      </section>

      <section class="panel">
        <div class="panel-title">设备状态评价（正常/注意/异常/严重）</div>
        <div class="level-row">
          <div v-for="lv in ['NORMAL', 'ATTENTION', 'ABNORMAL', 'SERIOUS']" :key="lv" class="level-cell">
            <span class="status-dot" :class="levelTone(lv)">{{ LEVEL_LABEL[lv] }}</span>
            <span class="level-count">{{ levelCount(lv) }} 台</span>
          </div>
        </div>
        <el-table :data="evaluation?.items || []" v-loading="loading" stripe max-height="360">
          <el-table-column prop="deviceCode" label="设备编号" width="120" />
          <el-table-column prop="deviceName" label="设备名称" min-width="160" />
          <el-table-column prop="healthScore" label="健康度" width="80" />
          <el-table-column label="状态评价" width="100">
            <template #default="{ row }">
              <span class="status-dot" :class="levelTone(row.stateLevel)">{{ row.stateLevelCn }}</span>
            </template>
          </el-table-column>
          <el-table-column prop="openDefects" label="未闭环缺陷" width="100" />
          <el-table-column prop="evalCycleMonths" label="评价周期(月)" width="100" />
          <el-table-column prop="nextEvaluationDate" label="下次评价日期" width="120" />
        </el-table>
      </section>

      <section class="panel">
        <div class="panel-title">下月工作建议</div>
        <ul class="suggest-list">
          <li v-for="(s, i) in report.suggestions || []" :key="i">{{ s }}</li>
        </ul>
      </section>
    </template>
  </div>
</template>

<style scoped>
.report-title { display: flex; align-items: baseline; gap: 12px; margin-bottom: 16px; }
.report-month { font-size: 22px; font-weight: 700; color: var(--text); }
.metric-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(170px, 1fr)); gap: 14px; }
.metric { padding: 14px 16px; border: 1px solid var(--border-soft); border-radius: 10px; }
.metric__label { font-size: 12px; color: var(--text-subtle, #8a93a3); }
.metric__value { font-size: 26px; font-weight: 700; color: var(--text); margin: 6px 0 2px; }
.metric__unit { font-size: 13px; font-weight: 400; margin-left: 2px; }
.metric__sub { font-size: 12px; color: var(--text-subtle, #8a93a3); }
.panel-title { font-size: 14px; font-weight: 600; color: var(--text); margin-bottom: 14px; }
.level-row { display: flex; gap: 28px; margin-bottom: 14px; }
.level-cell { display: flex; align-items: center; gap: 8px; }
.level-count { font-size: 16px; font-weight: 600; color: var(--text); }
.suggest-list { margin: 0; padding-left: 18px; color: var(--text); line-height: 2; }
</style>
