<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { feedbackApi, type FeedbackItem } from '../api'
import PageHeader from '../components/PageHeader.vue'
import StatCard from '../components/StatCard.vue'
import { exportCsv } from '../utils/export'

const TYPE_OPTIONS = [
  { label: '试用申请', value: 'APPLY' },
  { label: '改进建议', value: 'SUGGESTION' },
  { label: '问题反馈', value: 'ISSUE' },
  { label: '好评', value: 'PRAISE' }
]
const TYPE_LABEL: Record<string, string> = { APPLY: '试用申请', SUGGESTION: '改进建议', ISSUE: '问题反馈', PRAISE: '好评' }
const TYPE_TAG: Record<string, 'success' | 'warning' | 'danger' | 'info'> = {
  APPLY: 'info', SUGGESTION: 'warning', ISSUE: 'danger', PRAISE: 'success'
}

const loading = ref(false)
const submitting = ref(false)
const stats = ref<{ total: number; byType: Record<string, number>; avgSatisfaction: number; satisfactionSamples: number }>({
  total: 0, byType: {}, avgSatisfaction: 0, satisfactionSamples: 0
})
const list = ref<FeedbackItem[]>([])
const total = ref(0)
const query = ref({ type: '', pageNum: 1, pageSize: 10 })
const form = ref<FeedbackItem>({ type: 'SUGGESTION', org: '', role: '', contact: '', satisfaction: 5, content: '' })

async function loadStats() {
  try {
    stats.value = await feedbackApi.stats()
  } catch {
    // 统计失败不影响反馈提交
  }
}

async function loadList() {
  loading.value = true
  try {
    const res = await feedbackApi.page(query.value)
    list.value = res.records || []
    total.value = res.total || 0
  } catch {
    list.value = []
  } finally {
    loading.value = false
  }
}

async function submit() {
  if (!form.value.content.trim()) {
    ElMessage.warning('请填写反馈内容')
    return
  }
  submitting.value = true
  try {
    await feedbackApi.submit(form.value)
    ElMessage.success('反馈已提交，感谢您的支持')
    form.value = { type: 'SUGGESTION', org: form.value.org, role: form.value.role, contact: form.value.contact, satisfaction: 5, content: '' }
    await Promise.all([loadStats(), loadList()])
  } catch (e: any) {
    if (e?.message) ElMessage.error(e.message)
  } finally {
    submitting.value = false
  }
}

function exportAll() {
  if (!list.value.length) {
    ElMessage.warning('暂无可导出的反馈记录')
    return
  }
  exportCsv('试点反馈与试用申请', [
    { key: 'typeCn', label: '类型' },
    { key: 'org', label: '使用单位/部门' },
    { key: 'role', label: '使用角色' },
    { key: 'contact', label: '联系方式' },
    { key: 'satisfaction', label: '满意度' },
    { key: 'content', label: '反馈内容' },
    { key: 'createTime', label: '提交时间' }
  ], list.value.map(f => ({ ...f, typeCn: TYPE_LABEL[f.type] || f.type })))
  ElMessage.success('已导出反馈明细')
}

const totalTone = computed(() => (stats.value.total > 0 ? 'success' : 'warning'))
const satTone = computed(() => (stats.value.avgSatisfaction >= 4 ? 'success' : stats.value.avgSatisfaction >= 3 ? 'warning' : 'danger'))

onMounted(() => { loadStats(); loadList() })
</script>

<template>
  <div class="page" v-loading="loading">
    <PageHeader title="试点反馈与试用申请" desc="真实使用方的试用申请、建议、问题与好评——支撑《试点运行报告》与「明确使用方/受益方」">
      <el-button @click="exportAll">导出反馈明细</el-button>
    </PageHeader>

    <section class="panel">
      <div class="stat-grid">
        <StatCard label="反馈总数" :value="stats.total" unit="条" :tone="totalTone" />
        <StatCard label="试用申请" :value="stats.byType?.APPLY ?? 0" unit="条" />
        <StatCard label="改进建议" :value="stats.byType?.SUGGESTION ?? 0" unit="条" />
        <StatCard label="平均满意度" :value="stats.avgSatisfaction" unit="/ 5" :tone="satTone" />
      </div>
    </section>

    <section class="panel">
      <div class="panel__head">
        <div class="panel__title">提交反馈</div>
      </div>
      <div class="fb-form">
        <el-select v-model="form.type" style="width:140px">
          <el-option v-for="o in TYPE_OPTIONS" :key="o.value" :label="o.label" :value="o.value" />
        </el-select>
        <el-input v-model="form.org" placeholder="使用单位 / 部门" style="width:220px" />
        <el-input v-model="form.role" placeholder="使用角色" style="width:150px" />
        <el-input v-model="form.contact" placeholder="联系方式（脱敏展示）" style="width:190px" />
        <div class="fb-rate">
          <span class="text-subtle">满意度</span>
          <el-rate v-model="form.satisfaction" />
        </div>
      </div>
      <el-input v-model="form.content" type="textarea" :rows="3" maxlength="1000" show-word-limit
                placeholder="请描述您的使用体验、建议或遇到的问题" style="margin-top:12px" />
      <div style="margin-top:10px">
        <el-button type="primary" :loading="submitting" @click="submit">提交反馈</el-button>
      </div>
    </section>

    <section class="panel">
      <div class="panel__head">
        <div class="panel__title">反馈明细</div>
        <el-select v-model="query.type" placeholder="全部类型" clearable style="width:150px" @change="query.pageNum = 1; loadList()">
          <el-option v-for="o in TYPE_OPTIONS" :key="o.value" :label="o.label" :value="o.value" />
        </el-select>
      </div>
      <el-table :data="list" stripe size="small" style="margin-top:12px">
        <el-table-column label="类型" width="100">
          <template #default="{ row }">
            <el-tag :type="TYPE_TAG[row.type] || 'info'" effect="light">{{ TYPE_LABEL[row.type] || row.type }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="org" label="使用单位/部门" min-width="180" show-overflow-tooltip />
        <el-table-column prop="role" label="使用角色" width="110" />
        <el-table-column prop="contact" label="联系方式" width="130" />
        <el-table-column label="满意度" width="110">
          <template #default="{ row }">
            <el-rate :model-value="row.satisfaction || 0" disabled size="small" />
          </template>
        </el-table-column>
        <el-table-column prop="content" label="反馈内容" min-width="260" show-overflow-tooltip />
        <el-table-column prop="createTime" label="提交时间" width="180" />
        <template #empty>
          <div class="empty-note">暂无反馈记录，可在上方表单提交第一条。</div>
        </template>
      </el-table>
      <div class="pager">
        <el-pagination layout="total, prev, pager, next" :total="total"
                       :page-size="query.pageSize" :current-page="query.pageNum"
                       @current-change="(p: number) => { query.pageNum = p; loadList() }" />
      </div>
    </section>
  </div>
</template>

<style scoped>
.stat-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px; }
.fb-form { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.fb-rate { display: flex; align-items: center; gap: 8px; }
.pager { display: flex; justify-content: flex-end; margin-top: 12px; }
@media (max-width: 1100px) { .stat-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
</style>