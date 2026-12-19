<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { authApi } from '../api'
import { clearAuth } from '../utils/auth'

const router = useRouter()
const route = useRoute()
const forced = computed(() => route.query.force === '1')
const loading = ref(false)
const status = ref<Record<string, any>>({})
const setupResult = ref<Record<string, any> | null>(null)
const setupVisible = ref(false)
const setupPassword = ref('')
const otpCode = ref('')
const disablePassword = ref('')
const disableCode = ref('')
const pwd = reactive({ oldPassword: '', newPassword: '', confirm: '' })

async function loadStatus() {
  loading.value = true
  try { status.value = await authApi.mfaStatus() } finally { loading.value = false }
}

async function beginSetup() {
  if (!setupPassword.value) { ElMessage.warning('请输入当前密码'); return }
  setupResult.value = await authApi.mfaSetup(setupPassword.value)
  setupVisible.value = true
}

async function enableMfa() {
  if (!/^\d{6}$/.test(otpCode.value.trim())) { ElMessage.warning('请输入 6 位动态验证码'); return }
  await authApi.mfaEnable(otpCode.value.trim())
  ElMessage.success('两步验证已启用，下次登录需要动态验证码')
  setupVisible.value = false
  otpCode.value = ''
  setupPassword.value = ''
  await loadStatus()
}

async function disableMfa() {
  await authApi.mfaDisable(disablePassword.value, disableCode.value.trim())
  ElMessage.success('两步验证已关闭，请重新登录')
  clearAuth()
  router.push('/login')
}

async function changePassword() {
  if (!pwd.oldPassword || !pwd.newPassword) { ElMessage.warning('请填写当前密码与新密码'); return }
  if (pwd.newPassword !== pwd.confirm) { ElMessage.warning('两次输入的新密码不一致'); return }
  await ElMessageBox.confirm('改密后当前登录会立即失效，需要重新登录。', '确认改密', { type: 'warning' })
  await authApi.changePassword(pwd.oldPassword, pwd.newPassword)
  ElMessage.success('密码已修改，请重新登录')
  clearAuth()
  router.push('/login')
}

function fmt(value?: string) { return value ? value.replace('T', ' ').slice(0, 16) : '未记录' }
onMounted(loadStatus)
</script>

<template>
  <div class="security" v-loading="loading">
    <header class="security-head">
      <div class="security-head__text">
        <span class="mono security-head__kicker">SECURITY / ACCOUNT CONTROL</span>
        <h1>账号安全</h1>
        <p>登录凭证、动态验证与会话撤销策略。高风险操作均写入安全审计。</p>
      </div>
      <div class="security-facts">
        <div><span>令牌有效期</span><b class="mono">08:00:00</b></div>
        <div><span>TOTP</span><b :class="{ 'is-warn': !status.enabled }">{{ status.enabled ? '已启用' : '未启用' }}</b></div>
        <div><span>最近改密</span><b class="mono">{{ fmt(status.passwordChangedAt) }}</b></div>
        <div><span>失败防护</span><b>3 次验证 · 5 次锁定</b></div>
      </div>
      <el-button @click="loadStatus">刷新</el-button>
    </header>

    <div v-if="forced" class="force-banner">
      <span class="mono">FORCE / PASSWORD RESET</span>
      <b>当前使用的是管理员重置的临时口令</b>
      <p>请先完成下方改密；改密成功后系统撤销当前会话并返回登录页。</p>
    </div>

    <div class="security-body">
      <aside class="security-index">
        <span class="mono">CONTROL INDEX</span>
        <a href="#mfa">01 <b>两步验证</b></a>
        <a href="#password">02 <b>修改口令</b></a>
        <div class="security-index__note">
          <span class="mono">POLICY</span>
          <p>口令至少 12 个字符，并与常见弱口令、账号、姓名和单位名称比对。</p>
        </div>
      </aside>

      <main class="security-main">
        <section id="mfa" class="control-section">
          <div class="control-head">
            <span class="mono">01</span>
            <h2>两步验证（TOTP）</h2>
            <span class="control-state" :class="{ 'is-on': status.enabled }"><i></i>{{ status.enabled ? '已启用' : '未启用' }}</span>
          </div>

          <template v-if="!status.enabled">
            <div class="control-note">
              <span class="mono">RECOMMENDED</span>
              <p>启用后每次登录需输入验证器中的 6 位动态码，可显著降低口令泄露风险。密钥仅在初始化时显示一次。</p>
            </div>
            <div class="control-form">
              <label class="field"><span>当前密码</span>
                <el-input v-model="setupPassword" type="password" show-password placeholder="用于验证本人" />
              </label>
              <el-button type="primary" @click="beginSetup">生成 TOTP 密钥</el-button>
            </div>
            <p class="control-hint">当前为自建 TOTP，密钥保存在数据库字段中；生产部署应接入 KMS 加密与管理员重置流程。</p>
          </template>

          <template v-else>
            <div class="control-note is-ok">
              <span class="mono">ENABLED</span>
              <p>该账号登录已受动态验证码保护。关闭后当前全部会话将立即失效。</p>
            </div>
            <div class="control-form">
              <label class="field"><span>当前密码</span>
                <el-input v-model="disablePassword" type="password" show-password placeholder="当前密码" />
              </label>
              <label class="field"><span>动态验证码</span>
                <el-input v-model="disableCode" maxlength="6" placeholder="6 位动态码" />
              </label>
              <el-button type="danger" plain @click="disableMfa">关闭两步验证</el-button>
            </div>
          </template>
        </section>

        <section id="password" class="control-section">
          <div class="control-head">
            <span class="mono">02</span>
            <h2>修改登录口令</h2>
            <span class="control-state">改密即撤销全部会话</span>
          </div>

          <div class="control-form control-form--pwd">
            <label class="field"><span>当前密码</span>
              <el-input v-model="pwd.oldPassword" type="password" show-password placeholder="输入当前密码" />
            </label>
            <label class="field"><span>新密码</span>
              <el-input v-model="pwd.newPassword" type="password" show-password placeholder="至少 12 个字符，不含弱口令" />
            </label>
            <label class="field"><span>确认新密码</span>
              <el-input v-model="pwd.confirm" type="password" show-password placeholder="再次输入新密码" />
            </label>
            <el-button type="primary" @click="changePassword">修改并退出所有会话</el-button>
          </div>
          <div class="password-rule">
            <span class="mono">PASSWORD POLICY</span>
            <span>至少 12 字符</span><i></i><span>不包含常见弱口令</span><i></i><span>不包含账号 / 姓名 / 单位</span><i></i><span>改密后旧会话立即撤销</span>
          </div>
        </section>
      </main>
    </div>

    <el-dialog v-model="setupVisible" title="启用 TOTP 两步验证" width="620px">
      <div class="dialog-note">
        在支持 TOTP 的验证器中手动录入 Secret 或 otpauth URI，再输入当前 6 位动态码确认。密钥关闭后不再展示。
      </div>
      <div v-if="setupResult" class="secret-box">
        <div><span>SECRET</span><code>{{ setupResult.secret }}</code></div>
        <div><span>OTPAUTH</span><code>{{ setupResult.otpauthUri }}</code></div>
      </div>
      <div class="dialog-form">
        <el-input v-model="otpCode" maxlength="6" placeholder="验证器当前 6 位码" style="width:220px" />
        <el-button type="primary" @click="enableMfa">确认启用</el-button>
      </div>
    </el-dialog>
  </div>
</template>

<style scoped>
.security { display: flex; flex-direction: column; gap: 16px; }
.security-head {
  display: flex; align-items: center; gap: 26px;
  padding: 18px 22px; background: var(--bg-surface); border: 1px solid var(--border);
  border-left: 3px solid var(--ink-950);
}
.security-head__text { min-width: 0; }
.security-head__kicker { font-size: 8px; letter-spacing: .14em; color: var(--text-subtle); }
.security-head__text h1 { margin: 7px 0 0; font-size: 19px; font-weight: 600; color: var(--text-strong); }
.security-head__text p { margin: 5px 0 0; font-size: 10.5px; color: var(--text-subtle); }
.security-facts { margin-left: auto; display: flex; }
.security-facts > div { min-width: 108px; padding: 1px 16px; border-left: 1px solid var(--border); }
.security-facts span { display: block; font-size: 8.5px; color: var(--text-subtle); }
.security-facts b { display: block; margin-top: 4px; font-size: 11px; font-weight: 500; color: var(--text-strong); }
.security-facts b.is-warn { color: var(--warning); }

.force-banner { padding: 12px 18px; border: 1px solid #e3cba8; background: #fdf8f2; border-left: 3px solid #b0621c; }
.force-banner span { font-size: 8px; letter-spacing: .12em; color: #b0621c; }
.force-banner b { display: block; margin-top: 4px; font-size: 12px; color: var(--text-strong); }
.force-banner p { margin: 4px 0 0; font-size: 10px; color: var(--text-subtle); }

.security-body { display: grid; grid-template-columns: 210px minmax(0, 1fr); gap: 18px; align-items: start; }
.security-index { background: var(--bg-surface); border: 1px solid var(--border); padding: 18px; position: sticky; top: 16px; }
.security-index > span { display: block; font-size: 8px; letter-spacing: .14em; color: var(--text-subtle); padding-bottom: 10px; border-bottom: 1px solid var(--border); }
.security-index a { display: flex; gap: 9px; padding: 9px 0; border-bottom: 1px solid var(--border-soft); font-size: 9px; color: var(--text-subtle); text-decoration: none; }
.security-index a b { font-size: 10.5px; font-weight: 500; color: var(--text); }
.security-index a:hover b { color: #b0621c; }
.security-index__note { margin-top: 20px; padding-top: 14px; border-top: 1px solid var(--border-soft); }
.security-index__note span { font-size: 8px; letter-spacing: .12em; color: var(--text-subtle); }
.security-index__note p { margin: 5px 0 0; font-size: 9.5px; line-height: 1.8; color: var(--text-subtle); }

.security-main { background: var(--bg-surface); border: 1px solid var(--border); padding: 0 26px 8px; }
.control-section { padding: 24px 0; border-bottom: 1px solid var(--border); scroll-margin-top: 12px; }
.control-section:last-child { border-bottom: none; }
.control-head { display: flex; align-items: baseline; gap: 10px; margin-bottom: 16px; }
.control-head > span:first-child { font-size: 9px; color: #b0621c; }
.control-head h2 { margin: 0; font-size: 14px; font-weight: 600; color: var(--text-strong); }
.control-state { margin-left: auto; display: inline-flex; align-items: center; gap: 6px; font-size: 9.5px; color: var(--text-subtle); }
.control-state i { width: 5px; height: 5px; border-radius: 50%; background: var(--text-subtle); }
.control-state.is-on i { background: var(--success); }
.control-note { padding: 11px 14px; background: var(--bg-subtle); border-left: 2px solid var(--border-strong); margin-bottom: 14px; }
.control-note.is-ok { border-left-color: var(--success); background: var(--success-bg); }
.control-note span { font-size: 8px; letter-spacing: .1em; color: var(--text-subtle); }
.control-note p { margin: 4px 0 0; font-size: 10.5px; line-height: 1.75; color: var(--text-muted); }
.control-form { display: flex; align-items: flex-end; gap: 12px; flex-wrap: wrap; }
.control-form--pwd { display: grid; grid-template-columns: 1fr 1fr 1fr auto; }
.field { display: flex; flex-direction: column; gap: 5px; min-width: 180px; }
.field span { font-size: 9.5px; color: var(--text-subtle); }
.control-form :deep(.el-input__wrapper) { border-radius: 2px; box-shadow: 0 0 0 1px var(--border) inset; }
.control-form :deep(.el-input__wrapper.is-focus) { box-shadow: 0 0 0 1px var(--accent) inset; }
.control-hint { margin: 10px 0 0; font-size: 9px; color: var(--text-subtle); line-height: 1.7; }
.password-rule { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; padding-top: 14px; font-size: 9px; color: var(--text-subtle); }
.password-rule span:first-child { font-size: 8px; letter-spacing: .12em; color: #b0621c; }
.password-rule i { width: 1px; height: 9px; background: var(--border); }

.dialog-note { padding: 10px 12px; background: var(--bg-subtle); border-left: 2px solid var(--border-strong); font-size: 10.5px; line-height: 1.75; color: var(--text-subtle); margin-bottom: 14px; }
.secret-box { background: var(--ink-950); padding: 14px; margin-bottom: 16px; }
.secret-box > div { display: grid; grid-template-columns: 64px 1fr; gap: 10px; padding: 6px 0; }
.secret-box span { font-family: var(--font-mono); font-size: 8px; color: var(--ink-400); letter-spacing: .1em; }
.secret-box code { font-family: var(--font-mono); font-size: 11px; color: #e8e6e1; word-break: break-all; }
.dialog-form { display: flex; align-items: center; gap: 10px; }

@media (max-width: 1000px) {
  .security-head { flex-wrap: wrap; }
  .security-facts { margin-left: 0; width: 100%; border-top: 1px solid var(--border); padding-top: 10px; }
  .security-facts > div:first-child { border-left: none; padding-left: 0; }
  .security-head > .el-button { margin-left: auto; }
  .security-body { grid-template-columns: 1fr; }
  .security-index { position: static; display: flex; gap: 12px; flex-wrap: wrap; }
  .security-index > span, .security-index__note { display: none; }
  .security-index a { border-bottom: none; }
  .control-form--pwd { grid-template-columns: 1fr 1fr; }
}
@media (max-width: 680px) {
  .security-head { padding: 16px; }
  .security-facts { overflow-x: auto; }
  .security-facts > div { min-width: 92px; padding: 0 10px; }
  .security-main { padding: 0 16px 8px; }
  .control-form, .control-form--pwd { grid-template-columns: 1fr; display: flex; flex-direction: column; align-items: stretch; }
}
</style>