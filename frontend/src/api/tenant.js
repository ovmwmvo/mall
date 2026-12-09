import { CODES } from './codes'
import { call } from './request'

// 【平台 admin · 租户管理 API】
// 五个动作，对照后端 @MiniCmd 的 serviceCode：
//   tenant:list    GET  列表（支持 tenantName 模糊 / status 筛选 / 分页）
//   tenant:create  POST 新建
//   tenant:update  POST 改名称（编码是身份标识，不给改）
//   tenant:enable  POST 启用
//   tenant:disable POST 停用
//
// 只有运营平台超管能调用——后端 @MiniCmd(permission) + requirePlatformAdmin() 双重把关。

export function listTenants(params) {
  return call(CODES.TENANT_LIST, params)
}

export function createTenant(data) {
  return call(CODES.TENANT_CREATE, data, 'post')
}

// 配额可选：不传则后端保持原值（不会默默重置）
export function updateTenant(id, tenantName, maxUsers, maxMembers) {
  const data = { id, tenantName }
  if (maxUsers != null) data.maxUsers = maxUsers
  if (maxMembers != null) data.maxMembers = maxMembers
  return call(CODES.TENANT_UPDATE, data, 'post')
}

export function enableTenant(id) {
  return call(CODES.TENANT_ENABLE, { id }, 'post')
}

export function disableTenant(id) {
  return call(CODES.TENANT_DISABLE, { id }, 'post')
}
