<template>
  <div class="login-page">
    <el-card class="login-card">
      <h2>mall-pro 管理后台</h2>
      <el-form @keyup.enter="handleLogin">
        <el-form-item>
          <el-input v-model="username" placeholder="用户名" prefix-icon="User" size="large" />
        </el-form-item>
        <el-form-item>
          <el-input v-model="password" type="password" placeholder="密码"
                    prefix-icon="Lock" size="large" show-password />
        </el-form-item>
        <el-button type="primary" size="large" style="width:100%"
                   :loading="loading" @click="handleLogin">登录</el-button>
      </el-form>
      <p class="hint">测试账号：admin / 123456（运营平台）　shopadmin / 123456（商户）</p>
    </el-card>
  </div>
</template>

<script setup>
import { ref } from 'vue'
import { useUserStore } from '../store/user.js'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'

const username = ref('admin')
const password = ref('123456')
const loading = ref(false)
const router = useRouter()
const userStore = useUserStore()

async function handleLogin() {
  loading.value = true
  try {
    localStorage.removeItem('mall_user_type')
    await userStore.login(username.value, password.value)
    ElMessage.success('登录成功')
    router.push('/')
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
