<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Search } from '@element-plus/icons-vue'
import { kbApi } from '../api'
import PageHeader from '../components/PageHeader.vue'
import StatCard from '../components/StatCard.vue'

/**
 * 规程知识库：RAG 资产的可视化窗口。
 * 让「71 个电力规程知识块、BM25+向量混合检索」从接口描述变成可亲手验证的页面——
 * 评委可以现场输入任意运维问题，看检索命中与相关度。
 */
const stats = ref<Record<string, any>>({})
const query = ref('')
const results = ref<Array<Record<string, any>>>([])
const responseMessage = ref('')
const searching = ref(false)
const searched = ref(false)

const examples = [
  '接地刀闸位置异常 怎么处理',
  '红外测温 相对温差95% 判据',
  '绝缘手套多久检验一次',
  '突发停电 电梯困人 应急处置',
  '高压电工证多久复审一次',
  '网关离线后数据还能当实时值吗'
]

async function doSearch(q?: string) {
  const text = (q ?? query.value).trim()
  if (!text) {
    ElMessage.warning('请输入检索内容')
    return
  }
  if (q) query.value = q
  searching.value = true
  searched.value = true
  try {
    const data = await kbApi.search(text)
    results.value = (data?.results || []) as Array<Record<string, any>>
    responseMessage.value = data?.message || ''
  } catch {
    results.value = []
  } finally {
    searching.value = false
  }
}

function scoreText(r: Record<string, any>): string {
  const score = Number(r.score ?? 0)
  return score > 0 ? score.toFixed(3) : ''
}

onMounted(async () => {
  try {
    stats.value = await kbApi.stats()
  } catch {
    // 统计失败不阻塞检索
  }
})
</script>

<template>
  <div class="page">
    <PageHeader title="规程知识库" desc="权威来源、标准版本与原文出处可追溯；查不到可靠依据时明确拒答">
      <span class="kb-mode">BM25{{ stats.vectorReady ? ' + 向量语义' : '（当前）' }} · 来源分级</span>
    </PageHeader>

    <div class="stat-grid kb-stats">
      <StatCard label="规程知识块" :value="stats.chunks ?? '—'" unit="条" />
      <StatCard label="登记文档" :value="stats.documents ?? '—'" unit="份" />
      <StatCard label="权威来源文档" :value="stats.officialDocuments ?? '—'" unit="份" tone="success" />
      <StatCard label="当前检索通道" :value="stats.retrievalChannels ?? 1" unit="路" />
    </div>

    <section class="panel source-panel">
      <el-collapse>
        <el-collapse-item title="来源登记册：查看出版方、标准版本与原文链接" name="sources">
          <div class="source-list">
            <div v-for="s in stats.sources || []" :key="s.documentTitle" class="source-row">
              <div>
                <div class="source-title">{{ s.documentTitle }}</div>
                <div class="source-meta">{{ s.publisher }}<span v-if="s.version"> · {{ s.version }}</span></div>
              </div>
              <el-tag size="small" :type="s.official ? 'success' : 'warning'" effect="plain">
                {{ s.official ? '权威来源' : '待校内复核' }}
              </el-tag>
              <a v-if="s.sourceUrl" :href="s.sourceUrl" target="_blank" rel="noopener noreferrer" class="source-link">原文</a>
            </div>
          </div>
        </el-collapse-item>
      </el-collapse>
    </section>

    <section class="panel">
      <div class="kb-search">
        <el-input v-model="query" size="large" placeholder="输入运维问题，如「接地刀闸位置异常怎么处理」"
                  clearable @keydown.enter="doSearch()">
          <template #prefix><el-icon><Search /></el-icon></template>
        </el-input>
        <el-button type="primary" size="large" :loading="searching" @click="doSearch()">检索</el-button>
      </div>
      <div class="kb-examples">
        <span class="kb-examples__label">试试：</span>
        <button v-for="ex in examples" :key="ex" class="kb-chip" @click="doSearch(ex)">{{ ex }}</button>
      </div>
    </section>

    <section v-if="searched" v-loading="searching" class="panel">
      <div class="panel__head">
        <div class="panel__title">检索结果</div>
        <span class="kb-hit">{{ responseMessage || `命中 ${results.length} 条规程片段` }}</span>
      </div>
      <div v-if="results.length" class="kb-list">
        <div v-for="(r, i) in results" :key="i" class="kb-item">
          <div class="kb-item__head">
            <span class="kb-item__no tnum">{{ String(i + 1).padStart(2, '0') }}</span>
            <span class="kb-item__title">{{ r.title }}</span>
            <el-tag size="small" :type="r.official ? 'success' : 'warning'" effect="plain">
              {{ r.official ? '权威来源' : '待复核' }}
            </el-tag>
            <span v-if="scoreText(r)" class="kb-item__score tnum">排序分 {{ scoreText(r) }}</span>
          </div>
          <div class="kb-item__source">{{ r.publisher }}<span v-if="r.version"> · {{ r.version }}</span></div>
          <p class="kb-item__content">{{ r.content }}</p>
          <a v-if="r.sourceUrl" :href="r.sourceUrl" target="_blank" rel="noopener noreferrer" class="source-link kb-original">查看原始出处 ↗</a>
        </div>
      </div>
      <div v-else class="empty-note">未检索到可靠依据，系统不会编造规程答案。请调整问题或由运维人员补充正式资料。</div>
    </section>
  </div>
</template>

<style scoped>
.kb-stats { grid-template-columns: repeat(4, minmax(0, 1fr)); }
.kb-mode { font-size: 11px; color: var(--accent-strong); background: var(--accent-soft); border-radius: 999px; padding: 3px 10px; }

.kb-search { display: flex; gap: 10px; }
.kb-search :deep(.el-input) { flex: 1; }
.kb-examples { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; margin-top: 12px; }
.kb-examples__label { font-size: 12px; color: var(--text-subtle); }
.kb-chip {
  border: 1px solid var(--border); background: var(--bg-surface);
  border-radius: 999px; padding: 4px 12px; font-size: 12px; color: var(--text-muted);
  cursor: pointer; transition: all .15s ease;
}
.kb-chip:hover { border-color: var(--accent); color: var(--accent-strong); background: var(--accent-soft); }

.kb-hit { font-size: 12px; color: var(--text-subtle); }
.kb-list { display: flex; flex-direction: column; }
.kb-item { padding: 12px 0; border-bottom: 1px solid var(--border-soft); }
.kb-item:last-child { border-bottom: none; }
.kb-item__head { display: flex; align-items: baseline; gap: 10px; }
.kb-item__no { font-family: var(--font-mono); font-size: 11px; color: var(--accent-strong); font-weight: 600; }
.kb-item__title { font-size: 14px; font-weight: 600; color: var(--text-strong); }
.kb-item__score { margin-left: auto; font-size: 11px; color: var(--text-subtle); }
.kb-item__content { margin: 6px 0 0 26px; font-size: 13px; color: var(--text-muted); line-height: 1.8; }
.source-panel { margin-bottom:16px; padding:0 16px; }
.source-list { display:flex; flex-direction:column; max-height:420px; overflow:auto; }
.source-row { display:flex; align-items:center; gap:12px; padding:10px 0; border-bottom:1px solid var(--border-soft); }
.source-row > div:first-child { flex:1; min-width:0; }
.source-title { color:var(--text-strong); font-size:13px; font-weight:600; }
.source-meta { margin-top:3px; color:var(--text-subtle); font-size:11px; line-height:1.5; }
.source-link { flex:none; color:var(--accent-strong); font-size:12px; text-decoration:none; }
.source-link:hover { text-decoration:underline; }
.kb-item__source { margin:5px 0 0 26px; color:var(--text-subtle); font-size:11px; }
.kb-original { display:inline-block; margin:6px 0 0 26px; }
</style>
