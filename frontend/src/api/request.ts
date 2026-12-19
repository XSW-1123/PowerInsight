import axios from 'axios'
import { ElMessage } from 'element-plus'
import { clearAuth, getAuth } from '../utils/auth'
import router from '../router'

const request = axios.create({
  baseURL: '/api',
  timeout: 60000
})

/** 401 统一处理：清登录态并跳登录页（携带回跳地址；已在登录页时不跳，避免死循环）。 */
function handleUnauthorized() {
  clearAuth()
  const current = router.currentRoute.value
  if (current.path !== '/login') {
    router.push({ path: '/login', query: { redirect: current.fullPath } })
  }
}

// 登录态透传（后端暂不强制校验，生产可在网关统一启用）
request.interceptors.request.use((config) => {
  const auth = getAuth()
  if (auth?.token) config.headers.Authorization = `Bearer ${auth.token}`
  return config
})

request.interceptors.response.use(
  (resp) => {
    const body = resp.data
    if (body && typeof body === 'object' && 'code' in body) {
      if (body.code === 401) {
        handleUnauthorized()
        return Promise.reject(body)
      }
      if (body.code !== 0) {
        ElMessage.error(body.message || '请求失败')
        return Promise.reject(body)
      }
      return body.data
    }
    return body
  },
  (error) => {
    // 后端已按 REST 语义返回 4xx/5xx，错误信息在 response.data.message 中。
    // 无后端信封时不要把 Axios 英文异常直接暴露给值班人员。
    if (error?.response?.status === 401 || error?.response?.data?.code === 401) {
      handleUnauthorized()
      return Promise.reject(error)
    }
    const status = Number(error?.response?.status || 0)
    const serverMessage = error?.response?.data?.message
    const msg = serverMessage
      || (error?.code === 'ECONNABORTED' ? '请求超时，请检查网络后重试'
        : status === 403 ? '权限不足，无法执行该操作'
          : status === 429 ? '请求过于频繁，请稍后重试'
            : status >= 500 ? '服务暂不可用，请稍后重试'
              : '网络连接异常，请检查服务状态')
    ElMessage.error(msg)
    return Promise.reject(error)
  }
)

/**
 * 拦截器已剥离 Result 包装，实际返回的是业务数据 data，
 * 这里重声明返回值类型，避免调用方拿到 AxiosResponse 的错误类型推断。
 */
interface UnwrappedRequest {
  get<T = any>(url: string, config?: any): Promise<T>
  post<T = any>(url: string, data?: any, config?: any): Promise<T>
  put<T = any>(url: string, data?: any, config?: any): Promise<T>
  delete<T = any>(url: string, config?: any): Promise<T>
}

export default request as unknown as UnwrappedRequest