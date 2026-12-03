<template>
  <!-- 【第 3 步 · 登录页】照着写这个结构即可，样式已给 -->
  <div class="login-page">
    <el-card class="login-card">
      <h2>mall-pro 陪练项目</h2>
      <el-tabs v-model="activeTab" class="login-tabs">
        <el-tab-pane label="管理后台" name="admin" />
        <el-tab-pane label="业主端" name="member" />
      </el-tabs>
      <el-form @keyup.enter="handleLogin">
        <el-form-item v-if="activeTab === 'member'">
          <el-input v-model="tenantId" placeholder="小区/商家 ID（如 1）" prefix-icon="OfficeBuilding" size="large" />
        </el-form-item>
        <el-form-item>
          <el-input v-model="username" :placeholder="activeTab === 'member' ? '手机号/账号' : '用户名'"
                    prefix-icon="User" size="large" />
        </el-form-item>
        <el-form-item>
          <el-input v-model="password" type="password" placeholder="密码"
                    prefix-icon="Lock" size="large" show-password />
        </el-form-item>
        <el-button type="primary" size="large" style="width:100%"
                   :loading="loading" @click="handleLogin">登录</el-button>
      </el-form>
      <p class="hint" v-if="activeTab === 'admin'">测试账号：admin / 123456（运营平台）　shopadmin / 123456（商户）</p>
      <p class="hint" v-else>业主账号需先注册：填写小区 ID + 账号 + 密码，点下方"注册业主"</p>
      <el-button v-if="activeTab === 'member'" text type="primary" style="width:100%;margin-top:6px"
                 :loading="loading" @click="handleRegister">注册业主</el-button>
    </el-card>
  </div>
</template>

<script setup>
// 【第 3 步 · 登录页逻辑】
// 提示：
//   import { ref } from 'vue'
//   import { useRouter } from 'vue-router'
//   import { useUserStore } from '../store/user'
//   import { ElMessage } from 'element-plus'
//
//   const username = ref('admin')     -- ref 让普通变量变成响应式
//   const password = ref('123456')
//   const loading = ref(false)
//   const router = useRouter()
//   const userStore = useUserStore()
//
//   async function handleLogin() {
//     loading.value = true             -- 注意 ref 在 JS 里要 .value，模板里不用
//     try {
//       await userStore.login(username.value, password.value)
//       ElMessage.success('登录成功')
//       router.push('/')               -- 跳主布局
//     } finally {
//       loading.value = false          -- 成功失败都要转回按钮
//     }
//   }
//
// 分层要点：视图层只做"收集输入 → 调 store → 跳转"，不直接发请求。
//
// TODO: 写 script setup 部分
import {ref} from 'vue'
import {useUserStore} from '../store/user.js'
import {useRouter} from 'vue-router'
import {ElMessage} from 'element-plus'
import {memberLogin, memberRegister} from '../api/member.js'
const activeTab = ref('admin')
const username = ref('admin')
const password = ref('123456')
const tenantId = ref('1')
const loading = ref(false)
const router = useRouter()
const userStore = useUserStore()

async function handleLogin() {
  loading.value = true
  try{
    if (activeTab.value === 'member') {
      // C 端业主：token 同样存 mall_token，买家页面直接可用
      const data = await memberLogin(username.value, password.value, Number(tenantId.value))
      localStorage.setItem('mall_token', data.token)
      localStorage.setItem('mall_user_type', 'member')
      ElMessage.success('业主登录成功')
      router.push('/mall/home')
    } else {
      localStorage.removeItem('mall_user_type')
      await userStore.login(username.value, password.value)
      ElMessage.success('登录成功')
      router.push('/')
    }
  }finally{
    loading.value = false
  }
}

async function handleRegister() {
  loading.value = true
  try{
    await memberRegister(username.value, password.value, Number(tenantId.value), username.value)
    ElMessage.success('注册成功，请登录')
  }finally{
    loading.value = false
  }
}
</script>

<style scoped>
.login-page { min-height:100vh; display:flex; align-items:center; justify-content:center;
  background: linear-gradient(135deg, #e8f0fb, #f5f7fa); }
.login-card { width:420px; padding:20px; }
h2 { text-align:center; margin:0 0 4px; font-size:22px; }
.hint { text-align:center; color:#a8abb2; font-size:12px; margin:16px 0 0; line-height:1.6; }
</style>
