import { CODES } from './codes'
import { call } from './request'

// 【C1 · 用户管理 API】
// 任务：四个函数，把页面动作翻译成 serviceCode。
//
// 提示（对照后端 @MiniCmd 的 serviceCode，一个字都不能差）：
//   export function listUsers(params) {
//     return call('system:user:list', params)          -- GET，参数在 URL query
//   }
//   export function saveUser(data) {
//     return call('system:user:save', data, 'post')    -- POST，表单编码
//   }
//   export function deleteUser(id) {
//     return call('system:user:delete', { id }, 'post')
//   }
//   export function resetPwd(id) {
//     return call('system:user:resetPwd', { id }, 'post')
//   }
//
// 这一层依然是"业务动作 → serviceCode"的翻译层，组件不直接写字符串。

// TODO: 写四个导出函数
export function listUsers(params) {return call(CODES.USER_LIST, params)}
export function saveUser(data) {return call(CODES.USER_SAVE, data,'post')}
export function deleteUser(id) {return call(CODES.USER_DELETE, {id},'post')}
export function resetPwd(id,newPassword) {return call(CODES.USER_RESET_PWD, {id,newPassword},'post')}

// 【C2 · 角色管理 API】
// 任务：五个函数，对照后端 @MiniCmd 的 serviceCode（一个字都不能差）：
//
//   export function listRoles(params) {
//     return call('system:role:list', params)
//   }
//   export function saveRole(data) {
//     return call('system:role:save', data, 'post')
//   }
//   export function listMenus() {
//     return call('system:menu:list')
//   }
//   export function queryRoleMenuIds(roleId) {
//     return call('system:role:menuIds', { roleId })
//   }
//   export function assignMenu(roleId, menuIds) {
//     return call('system:role:assignMenu', { roleId, menuIds }, 'post')
//   }
//
// 注意 assignMenu 的 menuIds 是逗号串（如 "11,21"）——后端 RoleAssignMenuCmd 按逗号拆分。
//
// TODO: 写这五个导出函数
export function listRoles(params) {return call(CODES.ROLE_LIST,params)}
export function saveRole(data) {return call(CODES.ROLE_SAVE, data,'post')}
export function listMenus() {return call(CODES.MENU_LIST)}
export function queryRoleMenuIds(roleId){return call(CODES.ROLE_MENU_IDS,{roleId})}
export function assignMenu(roleId,menuIds){return call(CODES.ROLE_ASSIGN_MENU,{roleId,menuIds},'post')}

// 【菜单自身 CRUD】菜单管理页用：保存（新增/编辑共用）、删除
export function saveMenu(data){return call(CODES.MENU_SAVE,data,'post')}
export function deleteMenu(id){return call(CODES.MENU_DELETE,{id},'post')}



