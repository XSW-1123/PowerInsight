<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Hide, View } from '@element-plus/icons-vue'
import { llmServiceStatus, testLLMConnection, type LLMServiceStatus, type LLMTestResult } from '../api'
import {
  clearLLMConfig,
  loadLLMConfig,
  saveLLMConfig,
  type LLMConfigPayload,
  type SavedLLMConfig
} from '../utils/llmConfig'

const props = defineProps<{ modelValue: boolean }>()
const emit = defineEmits<{
  (event: 'update:modelValue', value: boolean): void
  (event: 'changed', value: SavedLLMConfig | null): void
}>()

const form = reactive<LLMConfigPayload>({ provider: 'HUAWEI_PANGU', baseUrl: '', apiKey: '', model: '', visionModel: '' })
const remember = ref(true)
const showKey = ref(false)
const advancedOpen = ref(false)
const testing = ref(false)
const result = ref<LLMTestResult | null>(null)
const service = ref<LLMServiceStatus | null>(null)
const hasSavedConfig = ref(false)
let testedFingerprint = ''

const PANGU_BASE = 'https://api.modelarts-maas.com/openai/v1'
const PANGU_MODELS = ['openpangu-2.0-pro', 'openpangu-2.0-flash']

const fingerprint = computed(() => JSON.stringify([
  form.baseUrl.trim(), form.apiKey, form.model.trim(), (form.visionModel || '').trim()
]))
const title = computed(() => hasSavedConfig.value ? '模型接入' : '接入自主模型')

function close() {
  emit('update:modelValue', false)
}

function hydrate() {
  const saved = loadLLMConfig()
  hasSavedConfig.value = !!saved
  form.baseUrl = saved?.baseUrl || ''
  form.apiKey = saved?.apiKey || ''
  form.model = saved?.model || ''
  form.visionModel = saved?.visionModel || ''
  form.provider = saved?.provider
    || (saved?.baseUrl?.includes('api.modelarts-maas.com') ? 'HUAWEI_PANGU' : 'CUSTOM')
  if (!saved) {
    form.provider = 'HUAWEI_PANGU'
    form.baseUrl = PANGU_BASE
    form.model = PANGU_MODELS[0]
  }
  remember.value = saved?.remember ?? true
  advancedOpen.value = !!saved?.visionModel
  testedFingerprint = saved ? JSON.stringify([
    saved.baseUrl, saved.apiKey, saved.model, saved.visionModel || ''
  ]) : ''
  result.value = saved ? {
    ok: true, model: saved.model, endpointHost: '', message: '已使用当前浏览器保存的配置'
  } : null
}

function onProviderChange(value: 'HUAWEI_PANGU' | 'CUSTOM') {
  if (value === 'HUAWEI_PANGU') {
    form.baseUrl = PANGU_BASE
    form.model = PANGU_MODELS[0]
  } else if (form.baseUrl === PANGU_BASE) {
    form.baseUrl = ''
    form.model = ''
  }
  testedFingerprint = ''
  result.value = null
}

function usePanguModel(model: string) {
  form.model = model
}

async function loadServiceStatus() {
  try {
    service.value = await llmServiceStatus()
  } catch {
    service.value = null
  }
}

watch(() => props.modelValue, (open) => {
  if (!open) return
  hydrate()
  loadServiceStatus()
})

watch(fingerprint, (value) => {
  if (value !== testedFingerprint) result.value = null
})

function validate(): string {
  if (!form.baseUrl.trim()) return '请填写模型服务地址'
  try {
    const parsed = new URL(form.baseUrl.trim())
    if (!['http:', 'https:'].includes(parsed.protocol)) return '服务地址必须使用 http 或 https'
  } catch {
    return '服务地址格式不正确'
  }
  if (!form.model.trim()) return '请填写模型名称'
  return ''
}

function payload(): LLMConfigPayload {
  return {
    baseUrl: form.baseUrl.trim(),
    apiKey: form.apiKey,
    model: form.model.trim(),
    ...(form.provider ? { provider: form.provider } : {}),
    ...(form.visionModel?.trim() ? { visionModel: form.visionModel.trim() } : {})
  }
}

async function runTest(showToast = true): Promise<boolean> {
  const error = validate()
  if (error) {
    ElMessage.warning(error)
    return false
  }
  const current = fingerprint.value
  testing.value = true
  result.value = null
  try {
    const data = await testLLMConnection(payload())
    result.value = data
    testedFingerprint = data.ok ? current : ''
    if (showToast) {
      if (data.ok) ElMessage.success(`连接成功 · ${data.latencyMs ?? '-'}ms`)
      else ElMessage.error('连接失败，请核对地址、密钥与模型名称')
    }
    return data.ok
  } catch (e: any) {
    result.value = {
      ok: false,
      model: form.model.trim(),
      endpointHost: '',
      message: e?.message || '连接测试失败'
    }
    testedFingerprint = ''
    if (showToast) ElMessage.error('连接测试未完成')
    return false
  } finally {
    testing.value = false
  }
}

async function save() {
  const error = validate()
  if (error) {
    ElMessage.warning(error)
    return
  }
  if (testedFingerprint !== fingerprint.value) {
    const passed = await runTest(false)
    if (!passed) return
  }
  const saved = saveLLMConfig(payload(), remember.value)
  hasSavedConfig.value = true
  emit('changed', saved)
  emit('update:modelValue', false)
  ElMessage.success(remember.value ? '模型配置已记住在此浏览器' : '模型配置已用于当前标签页')
}

function restoreDefault() {
  clearLLMConfig()
  hasSavedConfig.value = false
  form.baseUrl = ''
  form.apiKey = ''
  form.model = ''
  form.visionModel = ''
  form.provider = 'HUAWEI_PANGU'
  form.baseUrl = PANGU_BASE
  form.model = PANGU_MODELS[0]
  testedFingerprint = ''
  result.value = null
  emit('changed', null)
  emit('update:modelValue', false)
  ElMessage.success(service.value?.defaultConfigured ? '已恢复使用服务默认模型' : '已停用浏览器模型配置')
}
</script>

<template>
  <el-drawer :model-value="modelValue" direction="rtl" size="456px" class="model-drawer"
             :with-header="false" @update:model-value="emit('update:modelValue', $event)">
    <div class="drawer">
      <header class="drawer__head">
        <div>
          <div class="drawer__eyebrow">AGENT RUNTIME</div>
          <h2 class="drawer__title">{{ title }}</h2>
          <p class="drawer__desc">为当前浏览器接入 OpenAI 兼容模型，让工作台进入真实的工具自主规划。</p>
        </div>
        <button class="drawer__close" aria-label="关闭" @click="close">×</button>
      </header>

      <div class="service-line">
        <span class="service-line__dot" :class="{ 'is-on': service?.defaultConfigured }"></span>
        <template v-if="service?.defaultConfigured">
          服务默认：<span class="mono">{{ service.defaultModel }}</span>
        </template>
        <template v-else>服务端尚未配置默认模型</template>
      </div>

      <div class="form">
        <label class="field">
          <span class="field__label">模型服务</span>
          <el-select v-model="form.provider" @change="onProviderChange">
            <el-option label="华为云盘古 · MaaS" value="HUAWEI_PANGU" />
            <el-option label="自定义 OpenAI 兼容服务" value="CUSTOM" />
          </el-select>
          <span v-if="form.provider === 'HUAWEI_PANGU'" class="field__hint">
            使用华为云 MaaS 的 OpenAI 兼容接口，当前文档支持西南-贵阳一区域。
          </span>
        </label>

        <label class="field">
          <span class="field__label">服务地址</span>
          <el-input v-model="form.baseUrl"
                    :placeholder="form.provider === 'HUAWEI_PANGU' ? PANGU_BASE : 'https://api.deepseek.com/v1'"
                    spellcheck="false" />
          <span class="field__hint">OpenAI Chat Completions 兼容地址，可包含 /v1；须能被 AI 服务访问。</span>
        </label>

        <label class="field">
          <span class="field__label">模型名称</span>
          <el-input v-model="form.model"
                    :placeholder="form.provider === 'HUAWEI_PANGU' ? PANGU_MODELS[0] : 'deepseek-chat'"
                    spellcheck="false" />
          <template v-if="form.provider === 'HUAWEI_PANGU'">
            <span class="field__hint">盘古常用模型，需在 MaaS 控制台开通对应预置服务：</span>
            <div class="pangu-models">
              <button v-for="m in PANGU_MODELS" :key="m" type="button"
                      :class="['pangu-model', { 'is-active': form.model === m }]"
                      @click="usePanguModel(m)">{{ m }}</button>
            </div>
          </template>
        </label>

        <label class="field">
          <span class="field__label">API Key</span>
          <el-input v-model="form.apiKey" :type="showKey ? 'text' : 'password'" placeholder="sk-…"
                    autocomplete="off" spellcheck="false">
            <template #suffix>
              <button class="key-toggle" type="button" tabindex="-1" @click.prevent="showKey = !showKey">
                <el-icon><View v-if="!showKey" /><Hide v-else /></el-icon>
              </button>
            </template>
          </el-input>
          <span class="field__hint">本地无鉴权模型可留空；密钥不会写入任务库或审计日志。</span>
          <span v-if="form.provider === 'HUAWEI_PANGU'" class="field__hint">
            MaaS API Key 创建后通常需要几分钟生效，请以华为云控制台为准。
          </span>
        </label>

        <button class="advanced" type="button" @click="advancedOpen = !advancedOpen">
          <span class="advanced__chevron" :class="{ 'is-open': advancedOpen }">›</span>
          识图模型（可选）
        </button>
        <label v-if="advancedOpen" class="field field--advanced">
          <el-input v-model="form.visionModel" placeholder="留空则沿用对话模型" spellcheck="false" />
          <span class="field__hint">照片识别与红外分析使用该模型；需支持多模态输入。</span>
        </label>

        <label class="remember">
          <el-checkbox v-model="remember">在此浏览器记住此账号的配置</el-checkbox>
          <span>关闭后仅当前标签页有效；登录账号之间互不共享。</span>
        </label>
      </div>

      <div class="probe" :class="{ 'is-ok': result?.ok, 'is-fail': result && !result.ok }">
        <div class="probe__line">
          <span class="probe__label">连接状态</span>
          <span v-if="testing" class="probe__meta">正在发起真实对话…</span>
          <span v-else-if="result?.ok" class="probe__meta">
            可用<span v-if="result.latencyMs != null"> · {{ result.latencyMs }}ms</span>
          </span>
          <span v-else-if="result" class="probe__meta">不可用</span>
          <span v-else class="probe__meta">未测试</span>
        </div>
        <p class="probe__text">
          {{ testing ? '正在校验服务地址、密钥与模型名称。' : result?.message || '保存前将自动测试，不会仅凭地址格式判断可用。' }}
        </p>
        <p v-if="result?.sample" class="probe__sample mono">模型返回：{{ result.sample }}</p>
      </div>

      <footer class="drawer__foot">
        <button class="btn btn--quiet" type="button" :disabled="testing" @click="runTest()">测试连接</button>
        <button class="btn btn--primary" type="button" :disabled="testing" @click="save">
          {{ testing ? '验证中' : '保存并启用' }}
        </button>
      </footer>
      <button v-if="hasSavedConfig || service?.defaultConfigured" class="restore" type="button" @click="restoreDefault">
        {{ service?.defaultConfigured ? '恢复使用服务默认模型' : '停用当前浏览器配置' }}
      </button>
    </div>
  </el-drawer>
</template>

<style scoped>
.model-drawer :deep(.el-drawer__body) { padding: 0; background: var(--bg-surface); }
.drawer { height: 100%; display: flex; flex-direction: column; padding: 26px 26px 20px; overflow-y: auto; }
.drawer__head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; padding-bottom: 18px; border-bottom: 1px solid var(--border); }
.drawer__eyebrow { font-size: 10px; letter-spacing: .16em; color: var(--text-subtle); font-weight: 600; }
.drawer__title { margin: 7px 0 0; font-size: 19px; line-height: 1.35; font-weight: 600; color: var(--text-strong); letter-spacing: .01em; }
.drawer__desc { margin: 7px 0 0; max-width: 340px; font-size: 12px; line-height: 1.75; color: var(--text-muted); }
.drawer__close { flex: 0 0 auto; width: 28px; height: 28px; border: 1px solid var(--border); background: transparent; color: var(--text-muted); font-size: 19px; line-height: 1; cursor: pointer; border-radius: 3px; }
.drawer__close:hover { color: var(--text-strong); border-color: var(--border-strong); }

.service-line { display: flex; align-items: center; gap: 7px; margin-top: 17px; font-size: 11px; color: var(--text-muted); }
.service-line__dot { width: 6px; height: 6px; border-radius: 50%; background: var(--gray-300); }
.service-line__dot.is-on { background: var(--success, #2f855a); }

.form { display: flex; flex-direction: column; gap: 15px; margin-top: 18px; }
.field { display: flex; flex-direction: column; gap: 6px; }
.field__label { font-size: 12px; font-weight: 600; color: var(--text-strong); }
.field__hint { font-size: 11px; line-height: 1.65; color: var(--text-subtle); }
.field :deep(.el-select) { width: 100%; }
.field--advanced { margin-top: -7px; }
.pangu-models { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 1px; }
.pangu-model {
  padding: 3px 8px; border: 1px solid var(--border); border-radius: 2px;
  background: transparent; color: var(--text-muted);
  font-family: var(--font-mono, ui-monospace, SFMono-Regular, Consolas, monospace);
  font-size: 10px; cursor: pointer; transition: all .12s ease;
}
.pangu-model:hover { border-color: var(--border-strong); color: var(--text); }
.pangu-model.is-active { border-color: var(--accent); color: var(--accent-strong); background: var(--accent-soft); }
.key-toggle { border: 0; background: transparent; padding: 0; color: var(--text-subtle); cursor: pointer; display: inline-flex; }
.key-toggle:hover { color: var(--text); }
.advanced { display: inline-flex; align-items: center; gap: 6px; align-self: flex-start; margin-top: 1px; padding: 0; border: 0; background: transparent; color: var(--text-muted); font-size: 11px; cursor: pointer; }
.advanced:hover { color: var(--text-strong); }
.advanced__chevron { display: inline-block; transform: rotate(0deg); transition: transform .15s ease; font-size: 15px; line-height: 1; }
.advanced__chevron.is-open { transform: rotate(90deg); }

.remember { margin-top: 2px; padding-top: 13px; border-top: 1px dashed var(--border); }
.remember :deep(.el-checkbox__label) { font-size: 12px; color: var(--text); }
.remember > span { display: block; margin-top: 2px; font-size: 11px; line-height: 1.65; color: var(--text-subtle); }

.probe { margin-top: 18px; padding: 12px 13px; border: 1px solid var(--border); border-left: 2px solid var(--gray-300); border-radius: 2px; background: var(--bg-muted); }
.probe.is-ok { border-left-color: var(--success, #2f855a); }
.probe.is-fail { border-left-color: var(--danger, #c53030); }
.probe__line { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.probe__label { font-size: 11px; font-weight: 600; color: var(--text-strong); }
.probe__meta { font-size: 11px; color: var(--text-muted); }
.probe__text { margin: 6px 0 0; font-size: 11px; line-height: 1.7; color: var(--text-muted); }
.probe__sample { margin: 5px 0 0; font-size: 10px; color: var(--text-subtle); overflow-wrap: anywhere; }

.drawer__foot { display: flex; gap: 8px; margin-top: auto; padding-top: 24px; }
.btn { height: 34px; padding: 0 16px; border-radius: 3px; font-size: 12px; font-weight: 500; cursor: pointer; transition: background .12s ease, border-color .12s ease; }
.btn:disabled { opacity: .55; cursor: wait; }
.btn--quiet { flex: 0 0 auto; border: 1px solid var(--border-strong); background: transparent; color: var(--text); }
.btn--quiet:hover:not(:disabled) { background: var(--bg-muted); }
.btn--primary { flex: 1; border: 1px solid var(--accent); background: var(--accent); color: #fff; }
.btn--primary:hover:not(:disabled) { filter: brightness(.94); }
.restore { margin-top: 11px; align-self: center; border: 0; background: transparent; padding: 2px 4px; color: var(--text-subtle); font-size: 11px; cursor: pointer; }
.restore:hover { color: var(--text-muted); text-decoration: underline; }

@media (max-width: 520px) {
  .model-drawer { width: 100% !important; }
  .drawer { padding: 22px 18px 18px; }
  .drawer__desc { max-width: none; }
}
</style>