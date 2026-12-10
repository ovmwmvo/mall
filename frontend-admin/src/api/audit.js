import { CODES } from './codes'
import { call } from './request'

// 【平台 admin · 审计日志 API】
// 仅超管可用；params 在后端发布事件前已脱敏，密码/令牌显示为 ******。
export function listAudit(params) {
  return call(CODES.AUDIT_LIST, params)
}
