/** 浏览器本地 BYOK 模型配置：按登录用户隔离，可选跨会话记住。 */
import { getAuth } from './auth'

export interface LLMConfigPayload {
  baseUrl: string
  apiKey: string
  model: string
  visionModel?: string
  provider?: 'HUAWEI_PANGU' | 'CUSTOM'
}

export interface SavedLLMConfig extends LLMConfigPayload {
  remember: boolean
}

const PREFIX = 'pi-llm-model'

function storageKey(): string {
  return `${PREFIX}:${getAuth()?.username || 'anonymous'}`
}

export function loadLLMConfig(): SavedLLMConfig | null {
  const key = storageKey()
  try {
    const raw = localStorage.getItem(key)
    if (raw) return { ...(JSON.parse(raw) as LLMConfigPayload), remember: true }
    const sessionRaw = sessionStorage.getItem(key)
    if (sessionRaw) return { ...(JSON.parse(sessionRaw) as LLMConfigPayload), remember: false }
  } catch {
    // 隐私模式或损坏数据按未配置处理
  }
  return null
}

export function saveLLMConfig(config: LLMConfigPayload, remember: boolean): SavedLLMConfig {
  const key = storageKey()
  const clean: LLMConfigPayload = {
    baseUrl: config.baseUrl.trim().replace(/\/+$/, ''),
    apiKey: config.apiKey,
    model: config.model.trim(),
    ...(config.provider ? { provider: config.provider } : {}),
    ...(config.visionModel?.trim() ? { visionModel: config.visionModel.trim() } : {})
  }
  try {
    localStorage.removeItem(key)
    sessionStorage.removeItem(key)
    ;(remember ? localStorage : sessionStorage).setItem(key, JSON.stringify(clean))
  } catch {
    // 存储不可用时仍允许本次页面会话使用
  }
  return { ...clean, remember }
}

export function clearLLMConfig(): void {
  const key = storageKey()
  try {
    localStorage.removeItem(key)
    sessionStorage.removeItem(key)
  } catch {
    // ignore
  }
}

/** 不展示完整地址路径与密钥，只用于状态徽标。 */
export function endpointLabel(baseUrl: string): string {
  try {
    return new URL(baseUrl).host
  } catch {
    return '自定义服务'
  }
}