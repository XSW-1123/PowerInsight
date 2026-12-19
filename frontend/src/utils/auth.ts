/** 登录会话（演示级）：token 与用户信息存 localStorage，API 携带 Bearer 头。 */

export interface LoginUser {
  token: string
  userId: number
  username: string
  realName: string
  role: string
}

const KEY = 'pi-auth'

export function getAuth(): LoginUser | null {
  try {
    const raw = localStorage.getItem(KEY)
    return raw ? (JSON.parse(raw) as LoginUser) : null
  } catch {
    return null
  }
}

export function setAuth(user: LoginUser) {
  localStorage.setItem(KEY, JSON.stringify(user))
}

export function clearAuth() {
  localStorage.removeItem(KEY)
}

/** 角色判断：登录时保存的 role 命中任一给定角色即通过。 */
export function hasRole(...roles: string[]): boolean {
  const auth = getAuth()
  return !!auth && roles.includes(auth.role)
}
