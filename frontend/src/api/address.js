import { CODES } from './codes'
import { call } from './request'

// 【C 端 · 收货地址 API】
// 六个函数和后端 ServiceCodes.ADDRESS_* 一一对应。
// 归属校验全在后端：user_id 从 token 里取（userType=member），
// 前端不传 userId——传了也不认，防止改别人的地址。

export function listAddress() {
  return call(CODES.ADDRESS_LIST)
}

export function addressDetail(id) {
  return call(CODES.ADDRESS_DETAIL, { id })
}

export function addAddress(data) {
  // data: { receiver, phone, province, city, district, detail, isDefault }
  return call(CODES.ADDRESS_ADD, data, 'post')
}

export function updateAddress(data) {
  // data: 同上，多一个 id
  return call(CODES.ADDRESS_UPDATE, data, 'post')
}

export function deleteAddress(id) {
  return call(CODES.ADDRESS_DELETE, { id }, 'post')
}

export function setDefaultAddress(id) {
  return call(CODES.ADDRESS_SET_DEFAULT, { id }, 'post')
}
