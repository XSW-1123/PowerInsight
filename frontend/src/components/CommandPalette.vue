<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { removeKey } from '../utils/storage'
import { getAuth } from '../utils/auth'
import { ChatDotRound, DataLine, Box, Calendar, Warning, Tickets, Search, Refresh, Delete, DocumentChecked, DataAnalysis, User, Lock, UserFilled, Monitor, TrendCharts, Lightning } from '@element-plus/icons-vue'

interface Command {
  id: string
  label: string
  group: '页面导航' | '快捷操作'
  icon: any
  keywords?: string[]
  run: () => void
}

const router = useRouter()
const auth = getAuth()
const visible = ref(false)
const keyword = ref('')
const cursor = ref(0)
const inputRef = ref<{ focus: () => void } | null>(null)

const commands: Command[] = [
  { id: 'nav-chat', label: '智能巡检工作台', group: '页面导航', icon: ChatDotRound, keywords: ['巡检', 'ai', '对话', '工作台'], run: () => router.push('/chat') },
  { id: 'nav-dashboard', label: '运维看板', group: '页面导航', icon: DataLine, keywords: ['首页', '总览'], run: () => router.push('/dashboard') },
  { id: 'nav-health', label: '设备健康中心', group: '页面导航', icon: TrendCharts, keywords: ['健康', '预测', '寿命'], run: () => router.push('/health') },
  { id: 'nav-twin', label: '数字孪生驾驶舱', group: '页面导航', icon: Monitor, keywords: ['接线图', '驾驶舱', '孪生'], run: () => router.push('/twin') },
  { id: 'nav-energy', label: '能耗与双碳', group: '页面导航', icon: Lightning, keywords: ['电量', '能耗', '碳'], run: () => router.push('/energy') },
  { id: 'nav-knowledge', label: '规程知识库', group: '页面导航', icon: DataLine, keywords: ['规程', '知识', '标准'], run: () => router.push('/knowledge') },
  { id: 'nav-device', label: '设备台账', group: '页面导航', icon: Box, keywords: ['设备', '台账', '变压器'], run: () => router.push('/device') },
  { id: 'nav-inspection', label: '巡检任务', group: '页面导航', icon: Calendar, keywords: ['巡检', '任务'], run: () => router.push('/inspection') },
  { id: 'nav-defect', label: '缺陷管理', group: '页面导航', icon: Warning, keywords: ['缺陷', '隐患'], run: () => router.push('/defect') },
  { id: 'nav-workorder', label: '工单闭环', group: '页面导航', icon: Tickets, keywords: ['工单', '派单', '闭环'], run: () => router.push('/work-order') },
  { id: 'nav-ticket', label: '两票管理', group: '页面导航', icon: DocumentChecked, keywords: ['两票', '操作票', '工作票'], run: () => router.push('/ticket') },
  { id: 'nav-handover', label: '交接班双签', group: '页面导航', icon: Tickets, keywords: ['交接班', '值班'], run: () => router.push('/handover') },
  { id: 'nav-report', label: '运行分析月报', group: '页面导航', icon: DataAnalysis, keywords: ['月报', '报表'], run: () => router.push('/report') },
  { id: 'nav-profile', label: '个人中心', group: '页面导航', icon: User, keywords: ['档案', '个人', '资质'], run: () => router.push('/profile') },
  { id: 'nav-account', label: '账号安全', group: '页面导航', icon: Lock, keywords: ['改密', 'mfa', '两步验证'], run: () => router.push('/account') },
  ...(auth?.role === 'ADMIN'
    ? [{ id: 'nav-admin', label: '用户与权限', group: '页面导航' as const, icon: UserFilled, keywords: ['审批', '账号', '实名', '停用'], run: () => router.push('/admin/users') }]
    : []),
  {
    id: 'act-refresh', label: '刷新当前页面数据', group: '快捷操作', icon: Refresh, keywords: ['刷新', '重载'],
    run: () => window.location.reload()
  },
  {
    id: 'act-clear', label: '清空智能巡检会话记录', group: '快捷操作', icon: Delete, keywords: ['清空', '会话'],
    run: () => {
      removeKey('pi-chat-history')
      router.push('/chat')
      window.location.reload()
    }
  }
]

const filtered = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  if (!kw) return commands
  return commands.filter(c => c.label.toLowerCase().includes(kw)
    || c.group.includes(kw)
    || (c.keywords || []).some(k => k.includes(kw)))
})

// 按分组展示，保持顺序稳定
const groups = computed(() => {
  const map = new Map<string, Command[]>()
  for (const c of filtered.value) {
    if (!map.has(c.group)) map.set(c.group, [])
    map.get(c.group)!.push(c)
  }
  return Array.from(map.entries()).map(([name, items]) => ({ name, items }))
})

const flat = computed(() => groups.value.flatMap(g => g.items))

function open() {
  visible.value = true
  keyword.value = ''
  cursor.value = 0
  nextTick(() => inputRef.value?.focus())
}

function close() {
  visible.value = false
}

function move(step: number) {
  const list = flat.value
  if (!list.length) return
  cursor.value = (cursor.value + step + list.length) % list.length
}

function choose(cmd?: Command) {
  const target = cmd || flat.value[cursor.value]
  if (!target) return
  close()
  target.run()
}

function onKeydown(e: KeyboardEvent) {
  if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') {
    e.preventDefault()
    visible.value ? close() : open()
    return
  }
  if (!visible.value) return
  if (e.key === 'Escape') {
    e.preventDefault()
    close()
  } else if (e.key === 'ArrowDown') {
    e.preventDefault()
    move(1)
  } else if (e.key === 'ArrowUp') {
    e.preventDefault()
    move(-1)
  } else if (e.key === 'Enter') {
    e.preventDefault()
    choose()
  }
}

onMounted(() => window.addEventListener('keydown', onKeydown))
onBeforeUnmount(() => window.removeEventListener('keydown', onKeydown))

defineExpose({ open })
</script>

<template>
  <teleport to="body">
    <transition name="cmdk">
      <div v-if="visible" class="cmdk-mask" @click.self="close">
        <div class="cmdk">
          <div class="cmdk__input">
            <el-icon class="cmdk__icon"><Search /></el-icon>
            <input ref="inputRef" v-model="keyword" placeholder="搜索页面或操作，例如：巡检、工单、账号" />
          </div>
          <div class="cmdk__list">
            <template v-for="g in groups" :key="g.name">
              <div class="cmdk__group">{{ g.name }}</div>
              <div v-for="c in g.items" :key="c.id"
                   class="cmdk__item"
                   :class="{ 'is-active': flat[cursor]?.id === c.id }"
                   @mouseenter="cursor = flat.findIndex(x => x.id === c.id)"
                   @click="choose(c)">
                <el-icon class="cmdk__item-icon"><component :is="c.icon" /></el-icon>
                <span>{{ c.label }}</span>
              </div>
            </template>
            <div v-if="!flat.length" class="cmdk__empty">
              未找到匹配的命令<br/>
              <span>试试“巡检”“工单”“账号”“审批”</span>
            </div>
          </div>
          <div class="cmdk__foot">
            <span><kbd>↑</kbd><kbd>↓</kbd> 选择 · <kbd>Enter</kbd> 执行 · <kbd>Esc</kbd> 关闭</span>
            <span class="mono">{{ flat.length }} COMMANDS</span>
          </div>
        </div>
      </div>
    </transition>
  </teleport>
</template>

<style scoped>
.cmdk-mask {
  position: fixed;
  inset: 0;
  z-index: 3000;
  background: rgba(15, 23, 42, 0.28);
  display: flex;
  justify-content: center;
  padding-top: 14vh;
}
.cmdk {
  width: 520px;
  max-width: calc(100vw - 32px);
  height: fit-content;
  background: var(--bg-surface);
  border: 1px solid var(--border);
  border-radius: var(--radius-lg);
  box-shadow: 0 18px 48px rgba(15, 23, 42, 0.18);
  overflow: hidden;
}
.cmdk__input {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 14px 16px;
  border-bottom: 1px solid var(--border-soft);
}
.cmdk__icon { color: var(--text-subtle); }
.cmdk__input input {
  flex: 1;
  border: none;
  outline: none;
  font-size: 14px;
  color: var(--text);
  background: transparent;
}
.cmdk__input input::placeholder { color: var(--text-subtle); }
.cmdk__list { max-height: 340px; overflow-y: auto; padding: 6px; }
.cmdk__group {
  font-size: 11px;
  color: var(--text-subtle);
  padding: 8px 10px 4px;
  letter-spacing: .06em;
}
.cmdk__item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 9px 10px;
  border-radius: var(--radius);
  font-size: 13px;
  color: var(--text);
  cursor: pointer;
}
.cmdk__item.is-active { background: var(--accent-soft); color: var(--accent-strong); }
.cmdk__item-icon { color: var(--text-subtle); }
.cmdk__item.is-active .cmdk__item-icon { color: var(--primary-600); }
.cmdk__empty { padding: 24px 0; text-align: center; color: var(--text-subtle); font-size: 12px; line-height: 1.9; }
.cmdk__empty span { font-size: 10px; color: var(--text-subtle); }
.cmdk__foot { display: flex; align-items: center; justify-content: space-between; padding: 8px 12px; border-top: 1px solid var(--border-soft); background: var(--bg-subtle); font-size: 9px; color: var(--text-subtle); }
.cmdk__foot kbd { display: inline-block; padding: 0 4px; border: 1px solid var(--border); border-radius: 2px; background: var(--bg-surface); font-family: var(--font-mono); font-size: 8px; }
.cmdk__foot .mono { font-size: 8px; letter-spacing: .1em; }

.cmdk-enter-active, .cmdk-leave-active { transition: opacity .14s ease; }
.cmdk-enter-from, .cmdk-leave-to { opacity: 0; }
</style>