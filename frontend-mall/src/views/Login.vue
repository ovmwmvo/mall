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
        <!-- 图形验证码：后端 member.captcha 生成（SVG），一次性校验；点击图片换一张 -->
        <el-form-item>
          <div class="captcha-row">
            <el-input v-model="captchaCode" placeholder="验证码" prefix-icon="Key" size="large"
                      maxlength="4" autocomplete="off" />
            <img v-if="captchaImage" :src="captchaImage" alt="验证码" title="点击刷新"
                 class="captcha-img" @click="loadCaptcha" />
          </div>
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
import { ref, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useUserStore } from '../store/user.js'
import { memberRegister, memberCaptcha } from '../api/member.js'

const username = ref('')
const password = ref('')
const tenantId = ref('1')
const loading = ref(false)
const router = useRouter()
const userStore = useUserStore()

// 验证码：captchaId 存服务端随机 id，captchaImage 是 SVG data URI（点击图片刷新）
const captchaId = ref('')
const captchaCode = ref('')
const captchaImage = ref('')

async function loadCaptcha() {
  captchaCode.value = ''
  try {
    const data = await memberCaptcha()
    captchaId.value = data.captchaId
    captchaImage.value = data.image
  } catch (e) {
    // 获取失败拦截器已提示，可点击重试（登录失败后会再自动拉一次）
  }
}

onMounted(loadCaptcha)

async function handleLogin() {
  loading.value = true
  try {
    await userStore.login(username.value, password.value, tenantId.value,
      captchaId.value, captchaCode.value)
    ElMessage.success('业主登录成功')
    router.push('/mall/home')
  } catch (e) {
    // 验证码一次性：登录失败后换一张
    await loadCaptcha()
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
.captcha-row { display:flex; gap:8px; width:100%; align-items:center; }
.captcha-img { height:40px; width:120px; flex-shrink:0; cursor:pointer; border-radius:4px;
  border:1px solid #dcdfe6; background:#f2f5fa; }
</style>
