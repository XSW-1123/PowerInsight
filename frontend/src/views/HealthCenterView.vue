<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { predictiveApi, type HealthPortrait, type HealthPortraitResult } from '../api'
import PageHeader from '../components/PageHeader.vue'
import StatCard from '../components/StatCard.vue'
import { exportCsv } from '../utils/export'

const loading = ref(false)
const data = ref<HealthPortraitResult | null>(null)
const keyword = ref('')
const riskFilter = ref('')

const RISK_META: Record<string, { label: string; type: 'danger' | 'warning' | 'info' | 'success' }> = {
  CRITICAL: { label: '紧急', type: 'danger' },
  HIGH: { label: '高风险', type: 'warning' },
  MEDIUM: { label: '关注', type: 'info' },
  LOW: { label: '平稳', type: 'success' }
}
const TREND_TEXT: Record<string, string> = { DECLINING: '快速劣化', SLOW_DECLINE: '缓慢下滑', STABLE: '平稳' }
const TYPE_CN: Record<string, string> = {
  TRANSFORMER: '变压器', SWITCHGEAR: '开关柜', METER: '计量表', CABINET: '配电柜'
}

const portraits = computed(() => data.value?.portraits || [])
const filtered = computed(() =>
  portraits.value.filter(p => {
    if (riskFilter.value && p.riskLevel !== riskFilter.value) return false
    if (keyword.value && !(`${p.deviceName}${p.deviceCode || ''}`.toLowerCase().includes(keyword.value.toLowerCase()))) return false
    return true
  })
)
const avgTone = computed(() => {
  const v = data.value?.avgHealthScore ?? 0
  return v >= 85 ? 'success' : v >= 70 ? 'warning' : 'danger'
})

function healthTone(score: number): 'success' | 'warning' | 'danger' {
  return score >= 85 ? 'success' : score >= 70 ? 'warning' : 'danger'
}
function windowText(p: HealthPortrait): string {
  if (p.healthScore < 70) return '已低于预警线'
  if (p.projectedDaysToWarning == null) return '速率平缓'
  return `约 ${p.projectedDaysToWarning} 天`
}

async function load() {
  loading.value = true
  try {
    data.value = await predictiveApi.healthPortrait()
  } catch {
    ElMessage.error('健康画像加载失败，请确认 AI 预测服务可用')
  } finally {
    loading.value = false
  }
}

function exportPortrait() {
  if (!portraits.value.length) {
    ElMessage.warning('暂无可导出的健康画像')
    return
  }
  exportCsv('设备健康画像与预测性维护', [
    { key: 'deviceName', label: '设备名称' },
    { key: 'deviceCode', label: '设备编号' },
    { key: 'deviceTypeCn', label: '类型' },
    { key: 'roomCode', label: '配电房' },
    { key: 'healthScore', label: '健康度' },
    { key: 'trendText', label: '劣化趋势' },
    { key: 'declinePerMonth', label: '劣化速率(点/月)' },
    { key: 'window', label: '剩余安全窗口' },
    { key: 'riskText', label: '风险等级' },
    { key: 'defectCount', label: '历史缺陷数' },
    { key: 'suggestion', label: '首要维护建议' }
  ], portraits.value.map(p => ({
    ...p,
    deviceTypeCn: TYPE_CN[p.deviceType || ''] || p.deviceType || '',
    trendText: TREND_TEXT[p.trend] || p.trend,
    window: windowText(p),
    riskText: RISK_META[p.riskLevel]?.label || p.riskLevel,
    suggestion: p.suggestions[0] || ''
  })))
  ElMessage.success('已导出健康画像数据')
}

onMounted(load)
</script>

<template>
  <div class="page" v-loading="loading">
    <PageHeader title="设备健康中心" desc="基于历史缺陷与运行数据建模的劣化趋势预测与维护建议——从定期检修走向预测性维护">
      <el-button @click="exportPortrait">导出画像</el-button>
      <el-button type="primary" @click="load">重新分析</el-button>
    </PageHeader>

    <section class="panel">
      <div class="stat-grid">
        <StatCard label="在册设备" :value="data?.total ?? 0" unit="台" />
        <StatCard label="平均健康度" :value="data?.avgHealthScore ?? 0" :tone="avgTone" />
        <StatCard label="需近期处置" :value="data?.needActionCount ?? 0" unit="台" :tone="(data?.needActionCount ?? 0) > 0 ? 'danger' : 'success'" />
        <StatCard label="紧急设备" :value="data?.byRisk?.CRITICAL ?? 0" unit="台" :tone="(data?.byRisk?.CRITICAL ?? 0) > 0 ? 'danger' : 'success'" />
      </div>
    </section>

    <section class="panel">
      <div class="panel__head">
        <div class="panel__title">健康画像（按健康度升序，风险优先）</div>
        <div class="filters">
          <el-input v-model="keyword" placeholder="按名称/编号筛选" clearable style="width:200px" />
          <el-select v-model="riskFilter" placeholder="风险等级" clearable style="width:140px">
            <el-option label="紧急" value="CRITICAL" />
            <el-option label="高风险" value="HIGH" />
            <el-option label="关注" value="MEDIUM" />
            <el-option label="平稳" value="LOW" />
          </el-select>
        </div>
      </div>

      <el-table :data="filtered" stripe size="small" style="margin-top:12px">
        <el-table-column type="expand">
          <template #default="{ row }">
            <div class="detail">
              <div class="detail__block">
                <div class="detail__title">劣化归因（可解释）</div>
                <div v-if="row.factors?.length" class="factors">
                  <div v-for="(f, i) in row.factors" :key="i" class="factor">
                    <span class="factor__type">{{ TYPE_CN[row.deviceType] || '' }} · {{ f.defectType }}</span>
                    <el-tag size="small" :type="f.defectLevel === 'CRITICAL' ? 'danger' : f.defectLevel === 'SERIOUS' ? 'warning' : 'info'" effect="plain">
                      {{ f.defectLevel }}
                    </el-tag>
                    <span class="factor__meta text-subtle">发生于 {{ f.daysAgo }} 天前，扣分 {{ f.impact }}</span>
                  </div>
                </div>
                <div v-else class="text-subtle" style="font-size:12px">无历史缺陷，健康度维持基线。</div>
              </div>
              <div class="detail__block">
                <div class="detail__title">维护建议</div>
                <ul class="suggests">
                  <li v-for="(s, i) in row.suggestions" :key="i">{{ s }}</li>
                </ul>
                <div class="text-subtle" style="font-size:11px;margin-top:6px">模型置信度 {{ row.confidence }}</div>
              </div>
            </div>
          </template>
        </el-table-column>
        <el-table-column prop="deviceName" label="设备名称" min-width="160" show-overflow-tooltip />
        <el-table-column prop="deviceCode" label="设备编号" width="120" />
        <el-table-column label="类型" width="100">
          <template #default="{ row }">{{ TYPE_CN[row.deviceType] || row.deviceType }}</template>
        </el-table-column>
        <el-table-column label="健康度" width="150">
          <template #default="{ row }">
            <el-progress :percentage="row.healthScore" :stroke-width="10" :status="row.healthScore < 70 ? 'exception' : row.healthScore < 85 ? 'warning' : 'success'" />
          </template>
        </el-table-column>
        <el-table-column label="劣化趋势" width="110">
          <template #default="{ row }">
            <span :class="{ 'trend-down': row.trend !== 'STABLE' }">{{ TREND_TEXT[row.trend] || row.trend }}</span>
          </template>
        </el-table-column>
        <el-table-column label="剩余安全窗口" width="130">
          <template #default="{ row }">{{ windowText(row) }}</template>
        </el-table-column>
        <el-table-column label="风险等级" width="100">
          <template #default="{ row }">
            <el-tag :type="RISK_META[row.riskLevel]?.type || 'info'" effect="light">{{ RISK_META[row.riskLevel]?.label || row.riskLevel }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="defectCount" label="历史缺陷" width="90" />
        <template #empty>
          <div class="empty-note">暂无健康画像数据。</div>
        </template>
      </el-table>
    </section>
  </div>
</template>

<style scoped>
.stat-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px; }
.filters { display: flex; gap: 10px; }
.trend-down { color: var(--warning); font-weight: 600; }

.detail { display: grid; grid-template-columns: 1fr 1fr; gap: 24px; padding: 4px 12px 10px; }
.detail__title { font-size: 12px; font-weight: 600; color: var(--text-strong); margin-bottom: 8px; }
.factors { display: flex; flex-direction: column; gap: 6px; }
.factor { display: flex; align-items: center; gap: 8px; font-size: 12px; }
.factor__type { color: var(--text); }
.factor__meta { font-size: 11px; }
.suggests { margin: 0; padding-left: 18px; font-size: 12px; color: var(--text-muted); line-height: 1.8; }

@media (max-width: 1100px) {
  .stat-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .detail { grid-template-columns: 1fr; }
}
</style>