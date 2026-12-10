<template>
  <div class="login-page">
    <el-card class="login-card">
      <h2>mall-pro 商城</h2>
      <el-form @keyup.enter="handleLogin">
        <el-form-item>
          <el-input v-model="tenantId" placeholder="小区/商家 ID（如 1）" prefix-icon="OfficeBuilding" size="large" />
        </el-form-item>
        <el-form-item>
          <el-input v-model="username" placeholder="手机号/账号" prefix-icon="User" size="large" />
        </el-form-item>
        <el-form-item>
          <el-input v-model="password" type="password" placeholder="密码"
                    prefix-icon="Lock" size="large" show-password />
        </el-form-item>
        <el-button type="primary" size="large" style="width:100%"
                   :loading="loading" @click="handleLogin">登录</el-button>
      </el-form>
      <p class="hint">业主账号需先注册：填写小区 ID + 账号 + 密码，点下方"注册业主"</p>
      <el-button text type="primary" style="width:100%;margin-top:6px"
                 :loading="loading" @click="handleRegister">注册业主</el-button>
    </el-card>
  </div>
</template>

<script setup>
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useUserStore } from '../store/user.js'
import { memberRegister } from '../api/member.js'

const username = ref('')
const password = ref('')
const tenantId = ref('1')
const loading = ref(false)
const router = useRouter()
const userStore = useUserStore()

async function handleLogin() {
  loading.value = true
  try {
    await userStore.login(username.value, password.value, tenantId.value)
    ElMessage.success('业主登录成功')
    router.push('/mall/home')
  } finally {
    loading.value = false
  }
}

async function handleRegister() {
  loading.value = true
  try {
    await memberRegister(username.value, password.value, Number(tenantId.value), username.value)
    ElMessage.success('注册成功，请登录')
  } finally {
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
