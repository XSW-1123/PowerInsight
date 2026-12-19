<script setup lang="ts">
import { onErrorCaptured, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'

const failed = ref(false)
const detail = ref('')
const route = useRoute()
const router = useRouter()

onErrorCaptured((error) => {
  failed.value = true
  detail.value = error instanceof Error ? error.message : String(error)
  console.error('[PowerInsight] 页面渲染异常', error)
  return false
})

// 切回其他页面时给用户一次恢复机会；若同一页再次异常，会重新进入兜底。
watch(() => route.fullPath, () => { failed.value = false })

function reload() { window.location.reload() }
function backDashboard() {
  failed.value = false
  router.push('/dashboard')
}
</script>

<template>
  <div v-if="failed" class="boundary">
    <div class="boundary__panel">
      <span class="mono boundary__code">RENDER / INTERRUPTED</span>
      <h1>页面加载出现异常</h1>
      <p>当前页面未能正常渲染。可以先重新加载；若仍失败，返回运维看板后重新进入。</p>
      <code v-if="detail" class="boundary__detail mono">{{ detail }}</code>
      <div class="boundary__actions">
        <el-button type="primary" @click="reload">重新加载</el-button>
        <el-button @click="backDashboard">返回运维看板</el-button>
      </div>
    </div>
  </div>
  <slot v-else />
</template>

<style scoped>
.boundary { min-height: 320px; display: flex; align-items: center; justify-content: center; padding: 40px 20px; }
.boundary__panel { width: 560px; max-width: 100%; border: 1px solid var(--border); border-left: 3px solid #b03a2c; background: var(--bg-surface); padding: 28px 30px; }
.boundary__code { font-size: 8px; letter-spacing: .14em; color: #b03a2c; }
.boundary h1 { margin: 10px 0 7px; font-size: 18px; color: var(--text-strong); }
.boundary p { margin: 0 0 14px; font-size: 11.5px; line-height: 1.8; color: var(--text-subtle); }
.boundary__detail { display: block; padding: 9px 11px; margin-bottom: 16px; border: 1px solid var(--border-soft); background: var(--bg-subtle); font-size: 9.5px; color: var(--text-muted); word-break: break-all; }
.boundary__actions { display: flex; gap: 8px; }
</style>