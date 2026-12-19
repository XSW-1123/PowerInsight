import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import { getAuth, hasRole } from '../utils/auth'

const routes: RouteRecordRaw[] = [
  { path: '/', redirect: '/dashboard' },
  { path: '/login', name: 'login', component: () => import('../views/LoginView.vue'), meta: { title: '登录', public: true } },
  { path: '/register', name: 'register', component: () => import('../views/RegisterView.vue'), meta: { title: '实名注册', public: true } },
  { path: '/profile', name: 'profile', component: () => import('../views/ProfileView.vue'), meta: { title: '个人中心' } },
  { path: '/admin/users', name: 'userAdmin', component: () => import('../views/UserAdminView.vue'), meta: { title: '用户与权限', roles: ['ADMIN'] } },
  { path: '/chat', name: 'chat', component: () => import('../views/ChatView.vue'), meta: { title: '智能巡检工作台' } },
  { path: '/dashboard', name: 'dashboard', component: () => import('../views/DashboardView.vue'), meta: { title: '运维看板' } },
  { path: '/health', name: 'health', component: () => import('../views/HealthCenterView.vue'), meta: { title: '设备健康中心' } },
  { path: '/twin', name: 'twin', component: () => import('../views/DigitalTwinView.vue'), meta: { title: '数字孪生驾驶舱' } },
  { path: '/energy', name: 'energy', component: () => import('../views/EnergyView.vue'), meta: { title: '能耗与双碳' } },
  { path: '/device', name: 'device', component: () => import('../views/DeviceView.vue'), meta: { title: '设备台账' } },
  { path: '/inspection', name: 'inspection', component: () => import('../views/InspectionView.vue'), meta: { title: '巡检任务' } },
  { path: '/defect', name: 'defect', component: () => import('../views/DefectView.vue'), meta: { title: '缺陷管理' } },
  { path: '/work-order', name: 'workOrder', component: () => import('../views/WorkOrderView.vue'), meta: { title: '工单闭环' } },
  { path: '/ticket', name: 'ticket', component: () => import('../views/TicketView.vue'), meta: { title: '两票管理' } },
  { path: '/report', name: 'report', component: () => import('../views/ReportView.vue'), meta: { title: '运行分析月报' } },
  { path: '/handover', name: 'handover', component: () => import('../views/HandoverView.vue'), meta: { title: '交接班双签' } },
  { path: '/diagnostics', name: 'diagnostics', component: () => import('../views/DiagnosticsView.vue'), meta: { title: '系统诊断' } },
  { path: '/knowledge', name: 'knowledge', component: () => import('../views/KbView.vue'), meta: { title: '规程知识库' } },
  { path: '/governance', name: 'governance', component: () => import('../views/GovernanceView.vue'), meta: { title: '审计与合规' } },
  { path: '/account', name: 'account', component: () => import('../views/AccountSecurityView.vue'), meta: { title: '账号安全' } },
  { path: '/feedback', name: 'feedback', component: () => import('../views/FeedbackView.vue'), meta: { title: '试点反馈' } },
  { path: '/codearts', name: 'codearts', component: () => import('../views/CodeArtsView.vue'), meta: { title: '码道AI原生研发' } },
  { path: '/screen', name: 'screen', component: () => import('../views/ScreenView.vue'), meta: { title: '运维数据大屏', screen: true } },
  { path: '/:pathMatch(.*)*', name: 'notFound', component: () => import('../views/NotFoundView.vue'), meta: { title: '页面不存在' } }
]

const router = createRouter({
  history: createWebHistory(),
  routes,
  scrollBehavior: () => ({ top: 0 })
})

// 登录守卫：未登录访问业务页跳登录页；角色页由后端强制，前端只做导航收敛。
router.beforeEach((to) => {
  const authed = !!getAuth()
  if (!to.meta.public && !authed) {
    return { path: '/login', query: { redirect: to.fullPath } }
  }
  if ((to.path === '/login' || to.path === '/register') && authed) {
    return { path: '/dashboard' }
  }
  const roles = to.meta.roles as string[] | undefined
  if (roles?.length && !roles.some(role => hasRole(role))) {
    return { path: '/dashboard' }
  }
})

router.afterEach((to) => {
  const title = (to.meta.title as string) || ''
  document.title = title ? `${title} · 智巡电务` : '智巡电务 · 校园配电房智能运维管理系统'
})

export default router