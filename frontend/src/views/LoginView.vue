<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { authApi } from '../api'
import { setAuth } from '../utils/auth'

const router = useRouter()
const route = useRoute()
const form = reactive({ username: '', password: '', otpCode: '', captchaAnswer: '' })
const loading = ref(false)
const now = ref('')
const mfaRequired = ref(false)
const captcha = ref<{ captchaId: string; question: string } | null>(null)
const usernameRef = ref<{ focus: () => void } | null>(null)

/** 仅展示系统真实策略，不放置无法验证的“在线设备数”等装饰性指标。 */
const systemFacts = [
  ['认证', '实名账号 · TOTP 按岗位启用'],
  ['会话', '8 小时 · 改密即撤销'],
  ['审计', '登录与业务操作全量留痕'],
  ['版本', 'PowerInsight v1.6.0']
]

let clock: number | undefined

async function submit() {
  if (!form.username || !form.password) {
    ElMessage.warning('请输入用户名与密码')
    return
  }
  if (mfaRequired.value && !form.otpCode.trim()) {
    ElMessage.warning('请输入动态验证码')
    return
  }
  if (captcha.value && !form.captchaAnswer.trim()) {
    ElMessage.warning('请完成人机验证')
    return
  }
  await doLogin(form.username, form.password)
}

async function loadCaptcha() {
  try {
    captcha.value = await authApi.captcha()
    form.captchaAnswer = ''
  } catch {
    captcha.value = null
  }
}

async function doLogin(username: string, password: string) {
  loading.value = true
  try {
    const data = await authApi.login(username, password,
      form.otpCode.trim() || undefined, captcha.value?.captchaId, form.captchaAnswer.trim() || undefined)
    setAuth({
      token: data.token, userId: data.userId, username: data.username,
      realName: data.realName, role: data.role
    })
    // 只记住账号名，不保存口令；值班人员换班登录时少一次输入。
    localStorage.setItem('pi-last-username', data.username)
    ElMessage.success(`欢迎，${data.realName}`)
    if (data.mustChangePassword) {
      ElMessage.warning('当前为管理员重置的临时密码，请先修改密码')
      router.push('/account?force=1')
      return
    }
    const redirect = typeof route.query.redirect === 'string' ? route.query.redirect : '/'
    router.push(redirect)
  } catch (e: any) {
    if (e?.code === 4281) mfaRequired.value = true
    else if (e?.code === 4282) await loadCaptcha()
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  form.username = localStorage.getItem('pi-last-username') || ''
  nextTick(() => usernameRef.value?.focus())
  const tick = () => {
    const d = new Date()
    const pad = (n: number) => String(n).padStart(2, '0')
    now.value = `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
  }
  tick()
  clock = window.setInterval(tick, 1000)
})
onBeforeUnmount(() => clock && window.clearInterval(clock))
</script>

<template>
  <div class="access">
    <div class="access__grid" aria-hidden="true"></div>

    <aside class="terminal">
      <header class="terminal__head">
        <div class="brand">
          <svg class="brand__mark" viewBox="0 0 24 24" fill="none" aria-hidden="true">
            <rect x="1.5" y="1.5" width="21" height="21" rx="2" stroke="#8b9096" stroke-width="1.2"/>
            <line x1="5" y1="12" x2="19" y2="12" stroke="#b0621c" stroke-width="2.2"/>
            <line x1="9.5" y1="7" x2="9.5" y2="12" stroke="#8b9096" stroke-width="1"/>
            <line x1="15" y1="12" x2="15" y2="17" stroke="#8b9096" stroke-width="1"/>
            <circle cx="9.5" cy="6.2" r="1.4" fill="#e8e6e1"/>
            <circle cx="15" cy="17.8" r="1.4" fill="#e8e6e1"/>
          </svg>
          <div>
            <div class="brand__name">智巡电务</div>
            <div class="brand__sub">POWERINSIGHT / DISTRIBUTION O&amp;M</div>
          </div>
        </div>
        <div class="terminal__clock mono">{{ now }}</div>
      </header>

      <main class="terminal__main">
        <div class="terminal__kicker mono">AUTH / OPERATOR ACCESS</div>
        <h1 class="terminal__title">配电房运维<br/>值班终端</h1>
        <p class="terminal__lede">面向校园配电运维班组的实名制作业入口。登录身份、岗位权限与作业资质共同决定可执行的操作边界。</p>

        <dl class="facts">
          <div v-for="[k, v] in systemFacts" :key="k" class="facts__row">
            <dt>{{ k }}</dt>
            <dd class="mono">{{ v }}</dd>
          </div>
        </dl>

        <div class="bus" aria-hidden="true">
          <span class="bus__line"></span>
          <span class="bus__node"></span>
          <span class="bus__node bus__node--mid"></span>
          <span class="bus__node bus__node--end"></span>
          <span class="bus__label mono">10kV BUS / 配电房 I 段</span>
        </div>
      </main>

      <footer class="terminal__foot">
        <span>南京工程学院 · 后勤管理处配电运维中心</span>
        <span class="mono">内网部署 · 操作留痕</span>
      </footer>
    </aside>

    <main class="login-side">
      <section class="login-panel">
        <div class="login-panel__bar">
          <span class="mono">ACCESS / 01</span>
          <span class="mono">SECURE CHANNEL</span>
        </div>

        <div class="login-panel__body">
          <div class="login-heading">
            <h2>值班人员登录</h2>
            <p>仅限已通过实名审批的运维人员</p>
          </div>

          <form @submit.prevent="submit">
            <label class="field">
              <span class="field__label">登录账号</span>
              <el-input ref="usernameRef" v-model="form.username" name="username" autocomplete="username"
                        placeholder="输入工号或账号" size="large" @keydown.enter="submit" />
            </label>
            <label class="field">
              <span class="field__label">密码</span>
              <el-input v-model="form.password" type="password" name="password" autocomplete="current-password"
                        placeholder="输入登录密码" size="large" show-password @keydown.enter="submit" />
            </label>
            <label v-if="mfaRequired" class="field">
              <span class="field__label">动态验证码 <em>TOTP</em></span>
              <el-input v-model="form.otpCode" name="otp" autocomplete="one-time-code" maxlength="6"
                        placeholder="6 位动态验证码" size="large" @keydown.enter="submit" />
            </label>
            <div v-if="captcha" class="field">
              <span class="field__label">人机验证</span>
              <div class="captcha-row">
                <span class="captcha-question mono">{{ captcha.question }}</span>
                <el-input v-model="form.captchaAnswer" placeholder="答案" size="large" @keydown.enter="submit" />
                <el-button link @click="loadCaptcha">换一题</el-button>
              </div>
            </div>

            <button type="button" class="submit" :disabled="loading" @click="submit">
              <span>{{ loading ? '正在校验…' : '进入系统' }}</span>
              <span class="submit__arrow">→</span>
            </button>
          </form>

          <div class="login-links">
            <span>尚未开通账号？</span>
            <el-button link type="primary" @click="router.push('/register')">提交实名准入申请</el-button>
          </div>
          <div class="login-help-line">忘记密码请联系本单位管理员重置临时口令。</div>

          <div class="login-note">
            <span class="login-note__mark">i</span>
            <p>账号由单位管理员核验单位、工号与岗位后开通；登录、审批、停用等动作均写入安全审计。</p>
          </div>
        </div>

        <div class="login-panel__foot mono">
          <span>SESSION TTL 8H</span>
          <span>实名审批后开通</span>
        </div>
      </section>
    </main>
  </div>
</template>

<style scoped>
.access {
  min-height: 100%;
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(420px, 37%);
  background: var(--ink-950);
  position: relative;
  overflow: auto;
}
.access__grid {
  position: absolute; inset: 0; pointer-events: none; z-index: 0;
  background-image:
    linear-gradient(rgba(176,181,187,.045) 1px, transparent 1px),
    linear-gradient(90deg, rgba(176,181,187,.045) 1px, transparent 1px);
  background-size: 48px 48px;
  mask-image: linear-gradient(90deg, #000 0%, rgba(0,0,0,.55) 48%, transparent 82%);
}

/* ---------- 左：值班终端 ---------- */
.terminal {
  position: relative; z-index: 1;
  display: flex; flex-direction: column;
  padding: 40px 56px 30px;
  min-height: 100vh;
  color: #e8e6e1;
}
.terminal__head { display: flex; align-items: flex-start; justify-content: space-between; gap: 24px; }
.brand { display: flex; align-items: center; gap: 12px; }
.brand__mark { width: 26px; height: 26px; }
.brand__name { font-size: 15px; font-weight: 600; letter-spacing: .12em; color: #f0efec; }
.brand__sub { margin-top: 3px; font-family: var(--font-mono); font-size: 9px; letter-spacing: .12em; color: var(--ink-400); }
.terminal__clock { font-size: 11px; color: var(--ink-400); margin-top: 3px; letter-spacing: .04em; }

.terminal__main { flex: 1; display: flex; flex-direction: column; justify-content: center; max-width: 560px; padding: 40px 0 26px; }
.terminal__kicker { font-size: 10px; letter-spacing: .22em; color: #b0621c; margin-bottom: 18px; }
.terminal__title { margin: 0; font-size: clamp(32px, 4vw, 46px); line-height: 1.28; font-weight: 600; letter-spacing: .01em; color: #f4f3f0; }
.terminal__lede { max-width: 470px; margin: 18px 0 32px; font-size: 13px; line-height: 2; color: var(--ink-300); }

.facts { margin: 0; padding: 0; border-top: 1px solid rgba(176,181,187,.14); max-width: 470px; }
.facts__row { display: grid; grid-template-columns: 82px 1fr; gap: 18px; padding: 11px 0; border-bottom: 1px solid rgba(176,181,187,.10); }
.facts__row dt { font-size: 11px; letter-spacing: .08em; color: var(--ink-400); }
.facts__row dd { margin: 0; font-size: 11px; color: #d8d6d0; letter-spacing: .02em; }

.bus { position: relative; height: 46px; max-width: 470px; margin-top: 30px; opacity: .85; }
.bus__line { position: absolute; left: 0; right: 0; top: 16px; height: 1px; background: linear-gradient(90deg, rgba(176,98,28,.5), rgba(176,98,28,.12)); }
.bus__node { position: absolute; top: 12px; left: 0; width: 9px; height: 9px; border: 1px solid #8b9096; background: #121315; }
.bus__node--mid { left: 46%; }
.bus__node--end { left: calc(100% - 9px); }
.bus__label { position: absolute; left: 0; top: 26px; font-size: 9px; color: var(--ink-600); letter-spacing: .1em; }

.terminal__foot { display: flex; justify-content: space-between; gap: 20px; padding-top: 18px; border-top: 1px solid rgba(176,181,187,.10); font-size: 10px; color: var(--ink-600); }

/* ---------- 右：登录面板 ---------- */
.login-side {
  position: relative; z-index: 1;
  background: var(--bg-canvas);
  display: flex; align-items: center; justify-content: center;
  padding: 28px;
  border-left: 1px solid rgba(255,255,255,.06);
}
.login-panel {
  width: 100%; max-width: 390px;
  background: var(--bg-surface);
  border: 1px solid var(--border);
  border-radius: 2px;
  box-shadow: 0 18px 40px rgba(0,0,0,.18);
}
.login-panel__bar {
  display: flex; justify-content: space-between;
  padding: 9px 18px;
  border-bottom: 1px solid var(--border);
  background: var(--bg-subtle);
  font-size: 9px; letter-spacing: .12em; color: var(--text-subtle);
}
.login-panel__body { padding: 30px 28px 24px; }
.login-heading { margin-bottom: 24px; }
.login-heading h2 { margin: 0; font-size: 20px; font-weight: 600; letter-spacing: .01em; color: var(--text-strong); }
.login-heading p { margin: 6px 0 0; font-size: 11.5px; color: var(--text-subtle); }

.field { display: block; margin-bottom: 16px; }
.field__label { display: flex; align-items: center; justify-content: space-between; font-size: 11px; color: var(--text-muted); margin-bottom: 6px; letter-spacing: .04em; }
.field__label em { font-style: normal; font-family: var(--font-mono); font-size: 9px; color: var(--text-subtle); }
.login-panel :deep(.el-input__wrapper) { border-radius: 2px; box-shadow: 0 0 0 1px var(--border) inset; }
.login-panel :deep(.el-input__wrapper.is-focus) { box-shadow: 0 0 0 1px var(--accent) inset; }
.login-panel :deep(.el-input__inner) { font-size: 13px; }

.captcha-row { display: flex; align-items: center; gap: 8px; }
.captcha-question {
  flex: 0 0 auto; min-width: 104px; height: 40px; line-height: 40px;
  padding: 0 10px; background: var(--bg-subtle); border: 1px solid var(--border);
  font-size: 12px; color: var(--text-strong); text-align: center;
}
.captcha-row :deep(.el-input) { flex: 1; }

.submit {
  width: 100%; margin-top: 4px; padding: 0 16px; height: 44px;
  display: flex; align-items: center; justify-content: space-between;
  background: var(--primary-700); color: #f4f3f0; border: 1px solid var(--primary-700);
  border-radius: 2px; cursor: pointer; font-family: inherit; font-size: 13px; letter-spacing: .08em;
  transition: background .15s;
}
.submit:hover { background: var(--primary-800); }
.submit:disabled { opacity: .65; cursor: wait; }
.submit__arrow { font-family: var(--font-mono); font-size: 15px; color: #d08a45; }

.login-links { display: flex; align-items: center; justify-content: space-between; margin-top: 18px; padding-top: 14px; border-top: 1px solid var(--border-soft); font-size: 11px; color: var(--text-subtle); }
.login-links :deep(.el-button) { font-size: 11px; }
.login-help-line { margin-top: 6px; font-size: 9.5px; color: var(--text-subtle); }

.login-note { display: flex; gap: 10px; margin-top: 18px; padding: 10px 11px; background: var(--bg-subtle); border-left: 2px solid var(--border-strong); }
.login-note__mark { flex: 0 0 auto; width: 15px; height: 15px; line-height: 15px; text-align: center; border: 1px solid var(--border-strong); border-radius: 50%; font-family: var(--font-mono); font-size: 9px; color: var(--text-subtle); }
.login-note p { margin: 0; font-size: 10.5px; line-height: 1.75; color: var(--text-subtle); }

.login-panel__foot { display: flex; justify-content: space-between; padding: 9px 18px; border-top: 1px solid var(--border); background: var(--bg-subtle); font-size: 8.5px; letter-spacing: .1em; color: var(--text-subtle); }

@media (max-width: 900px) {
  .access { grid-template-columns: 1fr; background: var(--bg-canvas); }
  .access__grid { display: none; }
  .terminal { min-height: auto; padding: 28px 24px 24px; background: var(--ink-950); }
  .terminal__main { padding: 26px 0 12px; }
  .terminal__title { font-size: 28px; }
  .terminal__lede, .facts, .bus { display: none; }
  .terminal__foot { display: none; }
  .login-side { padding: 24px 16px 40px; border-left: none; }
  .login-panel { box-shadow: none; }
}
</style>