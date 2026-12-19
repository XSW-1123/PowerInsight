<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  ChatDotRound, DataLine, Box, Calendar, Warning, Tickets, Fold, Expand, User, Search, Odometer, TrendCharts, ChatLineSquare, MagicStick, Monitor, Lightning, Notebook, DocumentChecked, DataAnalysis, Lock, Bell, UserFilled, QuestionFilled
} from '@element-plus/icons-vue'
import CommandPalette from './components/CommandPalette.vue'
import AppErrorBoundary from './components/AppErrorBoundary.vue'
import { authApi, dashboardApi, notificationApi, userApi, type NotificationItem } from './api'
import { clearAuth, getAuth } from './utils/auth'

const route = useRoute()
const router = useRouter()
const active = computed(() => route.path)
/** 登录页与数据大屏：独立全屏布局，不渲染侧栏与顶栏。 */
const isBare = computed(() => route.meta.screen === true || route.meta.public === true)
const collapsed = ref(false)
const cmdkRef = ref<{ open: () => void } | null>(null)

type NavItem = { path: string; label: string; icon: any; badgeKey?: string; roles?: string[] }
const groups: Array<{ title: string; items: NavItem[] }> = [
  {
    title: '运维工作台',
    items: [{ path: '/chat', label: '智能巡检工作台', icon: ChatDotRound }]
  },
  {
    title: '数据分析',
    items: [
      { path: '/dashboard', label: '运维看板', icon: DataLine },
      { path: '/twin', label: '数字孪生驾驶舱', icon: Monitor },
      { path: '/energy', label: '能耗与双碳', icon: Lightning },
      { path: '/health', label: '设备健康中心', icon: TrendCharts }
    ]
  },
  {
    title: '资产与运维',
    items: [
      { path: '/device', label: '设备台账', icon: Box },
      { path: '/inspection', label: '巡检任务', icon: Calendar },
      { path: '/defect', label: '缺陷管理', icon: Warning, badgeKey: 'defectOpen' },
      { path: '/work-order', label: '工单闭环', icon: Tickets, badgeKey: 'orderUnclosed' },
      { path: '/ticket', label: '两票管理', icon: DocumentChecked },
      { path: '/report', label: '运行分析月报', icon: DataAnalysis },
      { path: '/handover', label: '交接班双签', icon: Tickets }
    ]
  },
  {
    title: '系统',
    items: [
      { path: '/profile', label: '个人中心', icon: User },
      { path: '/admin/users', label: '用户与权限', icon: UserFilled, badgeKey: 'pendingUsers', roles: ['ADMIN'] },
      { path: '/diagnostics', label: '系统诊断', icon: Odometer },
      { path: '/knowledge', label: '规程知识库', icon: Notebook },
      { path: '/governance', label: '审计与合规', icon: Lock },
      { path: '/account', label: '账号安全', icon: User },
      { path: '/feedback', label: '试点反馈', icon: ChatLineSquare },
      { path: '/codearts', label: '码道AI原生研发', icon: MagicStick }
    ]
  }
]
/** 导航按登录角色收敛；依赖 auth.value，角色切换后菜单会立即重算。 */
const visibleGroups = computed(() => {
  const role = auth.value?.role || ''
  return groups
    .map(g => ({ ...g, items: g.items.filter(i => !i.roles || i.roles.includes(role)) }))
    .filter(g => g.items.length > 0)
})

const health = ref({ ok: true, text: '服务正常' })
/** 待办角标：待处理缺陷 / 未闭环工单（借鉴 RuoYi 系菜单角标模式）。 */
const badges = ref<Record<string, number>>({})
let badgeTimer: number | undefined
const notifications = ref<NotificationItem[]>([])
const unreadCount = ref(0)

async function loadNotifications() {
  if (!auth.value) return
  try {
    const res = await notificationApi.unread()
    unreadCount.value = Number(res.count || 0)
  } catch { /* 通知失败不影响主流程 */ }
}

async function openNotifications() {
  try {
    notifications.value = await notificationApi.my()
    unreadCount.value = notifications.value.filter(n => !n.readFlag).length
  } catch { notifications.value = [] }
}

async function readNotification(n: NotificationItem) {
  if (!n.readFlag) {
    try { await notificationApi.read(n.id); n.readFlag = true; unreadCount.value = Math.max(0, unreadCount.value - 1) } catch { /* ignore */ }
  }
  if (n.bizType === 'DEFECT') router.push('/defect')
  else if (n.bizType === 'WORKORDER') router.push('/work-order')
  else router.push('/governance')
}

async function loadBadges() {
  try {
    const ov = await dashboardApi.overview()
    badges.value = {
      defectOpen: Number(ov.defectOpen ?? 0),
      orderUnclosed: Number(ov.orderUnclosed ?? 0),
      pendingUsers: badges.value.pendingUsers || 0
    }
    health.value = { ok: true, text: '服务正常' }
  } catch {
    // 后端暂不可用时保留上次计数，状态点转为异常
    health.value = { ok: false, text: '服务异常' }
  }
  // 管理员专属：待实名审批数量，作为账号治理待办角标。
  if (auth.value?.role === 'ADMIN') {
    try {
      const pending = await userApi.page({ status: 'PENDING', pageNum: 1, pageSize: 1 })
      badges.value.pendingUsers = Number(pending.total || 0)
    } catch { /* 账号治理角标失败不影响主流程 */ }
  }
}

/** 轮询仅在「已登录且页面可见」时进行（登出/后台标签页自动停止）。 */
function syncBadgePolling() {
  const shouldRun = !!auth.value && !document.hidden
  if (shouldRun && !badgeTimer) {
    loadBadges()
    loadNotifications()
    badgeTimer = window.setInterval(() => { loadBadges(); loadNotifications() }, 60000)
  } else if (!shouldRun && badgeTimer) {
    window.clearInterval(badgeTimer)
    badgeTimer = undefined
  }
}
function onVisibility() { syncBadgePolling() }

/** 挂载时校验本地会话是否仍有效（令牌 8h TTL），失效则清掉回登录页。 */
async function validateSession() {
  if (!auth.value) return
  try {
    const me = await authApi.me()
    if (me?.mustChangePassword && route.path !== '/account') {
      router.push('/account?force=1')
    }
  } catch {
    clearAuth()
    auth.value = null
    syncBadgePolling()
    router.push('/login')
  }
}

const auth = ref(getAuth())
const ROLE_LABEL: Record<string, string> = { ADMIN: '管理员', INSPECTOR: '巡检员', REPAIRER: '维修员' }
const roleLabel = computed(() => ROLE_LABEL[auth.value?.role || ''] || auth.value?.role || '')
// 登录/退出都伴随路由跳转，在路由变化时刷新身份展示并同步轮询
watch(active, () => { auth.value = getAuth(); syncBadgePolling() })

async function logout() {
  try {
    await authApi.logout()
  } catch {
    // 退出失败也继续清理本地会话
  }
  clearAuth()
  localStorage.removeItem('pi-chat-history')
  localStorage.removeItem('pi-pending-cmd')
  router.push('/login')
}

function go(path: string) {
  router.push(path)
}

function handleUserCommand(cmd: string | number | object) {
  if (cmd === 'profile') router.push('/profile')
  else if (cmd === 'account') router.push('/account')
  else if (cmd === 'userAdmin') router.push('/admin/users')
  else if (cmd === 'logout') logout()
}

/** 视口较窄时自动收起侧栏，避免挤压内容区。 */
function syncCollapse() {
  if (window.innerWidth < 1100) collapsed.value = true
}

onMounted(async () => {
  syncCollapse()
  window.addEventListener('resize', syncCollapse)
  try {
    await dashboardApi.health()
    health.value = { ok: true, text: '服务正常' }
  } catch {
    health.value = { ok: false, text: '服务异常' }
  }
  validateSession()
  syncBadgePolling()
  document.addEventListener('visibilitychange', onVisibility)
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', syncCollapse)
  document.removeEventListener('visibilitychange', onVisibility)
  if (badgeTimer) window.clearInterval(badgeTimer)
})
</script>

<template>
  <AppErrorBoundary v-if="isBare">
    <router-view v-slot="{ Component }">
      <transition name="page" mode="out-in">
        <component :is="Component" :key="route.path" />
      </transition>
    </router-view>
  </AppErrorBoundary>
  <div v-else class="app-shell">
    <aside class="app-aside" :class="{ 'is-collapsed': collapsed }">
      <div class="brand">
        <svg class="brand__mark" viewBox="0 0 24 24" fill="none" aria-hidden="true">
          <rect x="1.5" y="1.5" width="21" height="21" rx="4.5" stroke="#8b9096" stroke-width="1.4"/>
          <line x1="5.5" y1="12" x2="18.5" y2="12" stroke="#c9772e" stroke-width="2.6" stroke-linecap="round"/>
          <line x1="9.5" y1="7" x2="9.5" y2="12" stroke="#b0b5bb" stroke-width="1.3"/>
          <line x1="15" y1="12" x2="15" y2="17" stroke="#b0b5bb" stroke-width="1.3"/>
          <circle cx="9.5" cy="6.2" r="1.5" fill="#e8e6e1"/>
          <circle cx="15" cy="17.8" r="1.5" fill="#e8e6e1"/>
        </svg>
        <div v-show="!collapsed" class="brand__text">
          <div class="brand__name">智巡电务</div>
          <div class="brand__sub">PowerInsight O&M</div>
        </div>
      </div>

      <el-menu :default-active="active" class="nav" :collapse="collapsed"
               :collapse-transition="false" @select="go">
        <el-menu-item-group v-for="g in visibleGroups" :key="g.title">
          <template #title><span v-show="!collapsed" class="nav__group">{{ g.title }}</span></template>
          <el-menu-item v-for="m in g.items" :key="m.path" :index="m.path">
            <el-badge v-if="m.badgeKey" class="nav__badge" :value="badges[m.badgeKey] || 0"
                      :hidden="!(badges[m.badgeKey] > 0)" :max="99">
              <el-icon><component :is="m.icon" /></el-icon>
            </el-badge>
            <el-icon v-else><component :is="m.icon" /></el-icon>
            <template #title>{{ m.label }}</template>
          </el-menu-item>
        </el-menu-item-group>
      </el-menu>

      <div v-show="!collapsed" class="side-foot">
        <span class="side-foot__ver">PowerInsight v1.6.0</span>
        <span class="side-foot__env">内网部署</span>
      </div>
    </aside>

    <div class="app-body">
      <header class="app-topbar">
        <div class="topbar__left">
          <button class="icon-btn" :title="collapsed ? '展开菜单' : '收起菜单'"
                  @click="collapsed = !collapsed">
            <el-icon><component :is="collapsed ? Expand : Fold" /></el-icon>
          </button>
          <nav class="crumb">
            <span class="crumb__root">智巡电务</span>
            <span class="crumb__sep">/</span>
            <span class="crumb__cur">{{ route.meta.title || '校园配电房运维' }}</span>
          </nav>
        </div>
        <div class="topbar__right">
          <el-popover placement="bottom-end" :width="340" trigger="click">
            <template #reference>
              <button class="icon-btn" title="使用指南">
                <el-icon><QuestionFilled /></el-icon>
              </button>
            </template>
            <div class="guide">
              <div class="guide__head">
                <b>快速上手</b>
                <span class="mono">HELP / 01</span>
              </div>
              <div class="guide__row"><kbd>Ctrl K</kbd><span>搜索页面、打开个人中心或快捷操作</span></div>
              <div class="guide__row"><kbd>工作台</kbd><span>直接用一句话描述任务，例如“巡检 1 号变压器”</span></div>
              <div class="guide__row"><kbd>确认</kbd><span>新增、修改、停用等写操作会先请求确认</span></div>
              <div class="guide__row"><kbd>账号</kbd><span>个人中心查看档案与资质，账号安全修改口令</span></div>
              <p class="guide__foot">高风险操作会留下审计记录；停用或调岗会立即撤销旧会话。</p>
            </div>
          </el-popover>
          <button class="icon-btn search-btn" title="搜索页面或操作（Ctrl + K）" @click="cmdkRef?.open()">
            <el-icon><Search /></el-icon>
            <span class="kbd">Ctrl K</span>
          </button>
          <el-popover placement="bottom-end" :width="380" trigger="click" @show="openNotifications">
            <template #reference>
              <button class="icon-btn notif-btn" title="告警通知">
                <el-badge :value="unreadCount" :hidden="unreadCount === 0" :max="99">
                  <el-icon><Bell /></el-icon>
                </el-badge>
              </button>
            </template>
            <div class="notif-head">
              <b>告警通知</b>
              <span>{{ unreadCount }} 条未读</span>
            </div>
            <div v-if="!notifications.length" class="notif-empty">暂无通知</div>
            <div v-for="n in notifications" :key="n.id" class="notif-item" :class="{ 'is-unread': !n.readFlag }"
                 @click="readNotification(n)">
              <div class="notif-item__title">
                <span class="notif-dot" :class="`is-${n.severity.toLowerCase()}`"></span>{{ n.title }}
              </div>
              <div v-if="n.content" class="notif-item__content">{{ n.content }}</div>
              <div class="notif-item__time">{{ n.createdAt }}</div>
            </div>
          </el-popover>
          <span class="health" :class="health.ok ? 'is-ok' : 'is-bad'">
            <i class="health__dot"></i>{{ health.text }}
          </span>
          <el-dropdown v-if="auth" @command="handleUserCommand">
            <span class="who who--link">
              <el-icon><User /></el-icon>{{ auth.realName }}
              <span v-if="auth.realName !== roleLabel" class="who__role">{{ roleLabel }}</span>
            </span>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item disabled>{{ auth.username }} · {{ roleLabel }}</el-dropdown-item>
                <el-dropdown-item command="profile" divided>个人中心</el-dropdown-item>
                <el-dropdown-item command="account">账号安全</el-dropdown-item>
                <el-dropdown-item v-if="auth.role === 'ADMIN'" command="userAdmin">用户与权限</el-dropdown-item>
                <el-dropdown-item command="logout" divided>退出登录</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </header>

      <main class="app-main">
        <AppErrorBoundary>
          <router-view v-slot="{ Component }">
            <transition name="page" mode="out-in">
              <component :is="Component" :key="route.path" />
            </transition>
          </router-view>
        </AppErrorBoundary>
      </main>
    </div>

    <CommandPalette ref="cmdkRef" />
  </div>
</template>

<style scoped>
.app-shell { display: flex; height: 100%; background: var(--bg-canvas); }

/* ---------- 深石墨侧栏（调度终端风格） ---------- */
.app-aside {
  width: 226px;
  flex: 0 0 auto;
  background: var(--ink-950);
  display: flex;
  flex-direction: column;
  transition: width .18s ease;
}
.app-aside.is-collapsed { width: 64px; }
/* 收起态：品牌标识居中 */
.app-aside.is-collapsed .brand { justify-content: center; padding: 18px 0 16px; }

.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 18px 16px 16px;
  border-bottom: 1px solid rgba(255, 255, 255, 0.06);
}
/* 品牌标识：母线节点 SVG（铜排琥珀 + 中性灰） */
.brand__mark {
  width: 22px; height: 22px;
  flex: 0 0 auto;
}
.brand__text { min-width: 0; }
.brand__name { font-size: 14px; font-weight: 600; color: #e8edf3; letter-spacing: .06em; }
.brand__sub { font-size: 10px; color: var(--ink-400); margin-top: 2px; white-space: nowrap; letter-spacing: .08em; }

.nav {
  flex: 1;
  overflow-y: auto;
  border-right: none;
  padding: 8px 0 16px;
  background: transparent;
  --el-menu-bg-color: transparent;
  --el-menu-text-color: var(--ink-300);
  --el-menu-active-color: #ffffff;
  --el-menu-hover-bg-color: rgba(255, 255, 255, 0.05);
  --el-menu-item-height: 36px;
}
.nav :deep(.el-menu-item-group__title) { padding: 14px 16px 4px; line-height: 1.2; }
.nav__group {
  font-size: 10px; color: var(--ink-400);
  letter-spacing: .12em; text-transform: uppercase;
}
.nav :deep(.el-menu-item) {
  margin: 1px 8px;
  border-radius: 4px;
  font-size: 13px;
}
.nav :deep(.el-menu-item:hover) { color: #e8edf3; }
.nav :deep(.el-menu-item.is-active) {
  background: rgba(255, 255, 255, 0.05);
  color: #ffffff;
  font-weight: 500;
}
.nav :deep(.el-menu-item.is-active)::before {
  content: '';
  position: absolute;
  left: -8px; top: 8px; bottom: 8px;
  width: 2px;
  background: #d08a45;
}
/* 收起态：菜单项仅保留图标并水平垂直居中，去掉默认左缩进与图标右距 */
.app-aside.is-collapsed .nav :deep(.el-menu-item) {
  margin: 2px 6px;
  padding: 0 !important;
  display: flex;
  align-items: center;
  justify-content: center;
}
.app-aside.is-collapsed .nav :deep(.el-menu-item .el-icon) { margin-right: 0 !important; }
.app-aside.is-collapsed .nav :deep(.el-menu-item.is-active)::before { left: -6px; }
/* 收起态隐藏角标数字，避免挤压图标（待办数在展开态可见） */
.app-aside.is-collapsed .nav__badge :deep(.el-badge__content) { display: none; }
/* 收起态隐藏分组标题占位，避免组间出现大片空隙 */
.app-aside.is-collapsed .nav :deep(.el-menu-item-group__title) { display: none; height: 0; padding: 0; }
/* 深色侧栏内的角标 */
.nav__badge { line-height: 1; }
.notif-btn { position: relative; }
.notif-head { display: flex; justify-content: space-between; align-items: baseline; padding: 4px 2px 10px; border-bottom: 1px solid var(--border-soft); }
.notif-head span { font-size: 11px; color: var(--text-subtle); }
.notif-empty { padding: 24px 0; text-align: center; color: var(--text-subtle); font-size: 12px; }
.notif-item { padding: 10px 2px; border-bottom: 1px solid var(--border-soft); cursor: pointer; }
.notif-item:last-child { border-bottom: none; }
.notif-item:hover { background: var(--bg-soft); }
.notif-item.is-unread .notif-item__title { font-weight: 600; color: var(--text-strong); }
.notif-item__title { font-size: 12px; color: var(--text-strong); display: flex; align-items: center; gap: 6px; }
.notif-item__content { font-size: 11px; color: var(--text-subtle); margin-top: 4px; line-height: 1.5; }
.notif-item__time { font-size: 10px; color: var(--text-subtle); margin-top: 5px; }
.notif-dot { width: 6px; height: 6px; border-radius: 50%; background: var(--ink-400); flex: 0 0 auto; }
.notif-dot.is-critical { background: var(--el-color-danger); }
.notif-dot.is-warning { background: var(--el-color-warning); }
.notif-dot.is-info { background: var(--el-color-primary); }
.nav__badge :deep(.el-badge__content) {
  background-color: var(--ink-700);
  border-color: var(--ink-950);
  color: #d5dce6;
}

.side-foot {
  padding: 10px 16px 12px;
  border-top: 1px solid rgba(255, 255, 255, 0.06);
  display: flex; flex-direction: column; gap: 2px;
}
.side-foot__ver { font-size: 10px; color: var(--ink-400); letter-spacing: .04em; }
.side-foot__env { font-size: 10px; color: var(--ink-600); }

/* ---------- 顶栏 ---------- */
.app-body { flex: 1; min-width: 0; display: flex; flex-direction: column; }

.app-topbar {
  height: 50px;
  flex: 0 0 auto;
  background: var(--bg-surface);
  border-bottom: 1px solid var(--border);
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 18px;
}
.topbar__left { display: flex; align-items: center; gap: 10px; min-width: 0; }
.topbar__right { display: flex; align-items: center; gap: 16px; }

.icon-btn {
  width: 28px; height: 28px;
  display: flex; align-items: center; justify-content: center;
  border: 1px solid transparent;
  background: transparent;
  border-radius: var(--radius-sm);
  color: var(--text-muted);
  cursor: pointer;
  transition: background .15s ease, color .15s ease;
}
.icon-btn:hover { background: var(--bg-muted); color: var(--text); }

.crumb { display: flex; align-items: center; gap: 8px; font-size: var(--fs-sm); }
.crumb__root { color: var(--text-subtle); }
.crumb__sep { color: var(--gray-300); }
.crumb__cur { color: var(--text-strong); font-weight: 600; }

.health {
  display: inline-flex; align-items: center; gap: 6px;
  font-size: var(--fs-xs); color: var(--text-muted);
}
.health__dot { width: 6px; height: 6px; border-radius: 50%; background: var(--success); }
.health.is-bad .health__dot { background: var(--danger); }

.who {
  display: inline-flex; align-items: center; gap: 6px;
  font-size: var(--fs-sm); color: var(--text-muted);
  padding-left: 16px;
  border-left: 1px solid var(--border);
}
.who--link { cursor: pointer; outline: none; color: var(--text); }
.who__role { font-size: 11px; color: var(--text-subtle); }

.search-btn { width: auto; gap: 6px; padding: 0 8px; }
.kbd {
  font-size: 10px; color: var(--text-subtle);
  border: 1px solid var(--border); border-radius: 3px;
  padding: 1px 5px; line-height: 1.4;
}

/* 顶栏使用指南：可随时打开，不做打断式新手引导 */
.guide__head { display: flex; align-items: baseline; justify-content: space-between; padding-bottom: 9px; border-bottom: 1px solid var(--border); margin-bottom: 8px; }
.guide__head b { font-size: 13px; color: var(--text-strong); }
.guide__head span { font-size: 8px; letter-spacing: .12em; color: var(--text-subtle); }
.guide__row { display: grid; grid-template-columns: 54px 1fr; gap: 10px; align-items: start; padding: 7px 0; border-bottom: 1px solid var(--border-soft); font-size: 11px; line-height: 1.65; color: var(--text-muted); }
.guide__row kbd { display: inline-block; padding: 1px 5px; border: 1px solid var(--border-strong); border-radius: 2px; background: var(--bg-subtle); color: var(--text-strong); font-family: var(--font-mono); font-size: 9px; text-align: center; }
.guide__foot { margin: 10px 0 0; font-size: 9.5px; line-height: 1.7; color: var(--text-subtle); }

/* ---------- 内容区 ---------- */
.app-main { flex: 1; overflow-y: auto; padding: 18px 20px; }

.page-enter-active, .page-leave-active { transition: opacity .15s ease, transform .15s ease; }
.page-enter-from { opacity: 0; transform: translateY(4px); }
.page-leave-to { opacity: 0; transform: translateY(-2px); }

@media (max-width: 768px) {
  .app-aside { position: fixed; z-index: 20; height: 100%; }
  .who { display: none; }
}
</style>