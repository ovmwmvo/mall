<template>
  <!-- 【第8期 · 买家前台 Layout】完整版（布局是机械劳动，不用填）
       响应式：PC 显示顶部导航栏；手机显示顶部标题 + 底部 TabBar。 -->
  <div class="mall-layout">
    <header class="mall-header">
      <div class="header-inner">
        <div class="brand" @click="router.push('/mall/home')">mall-pro 商城</div>
        <!-- PC 顶部导航 -->
        <nav class="nav-pc">
          <router-link to="/mall/home">首页</router-link>
          <router-link to="/mall/cart">购物车</router-link>
          <router-link to="/mall/orders">我的订单</router-link>
          <router-link to="/mall/address">收货地址</router-link>
          <router-link to="/mall/seckill">秒杀</router-link>
        </nav>
        <div class="header-right">
          <span class="nickname">{{ userStore.info?.nickname || '游客' }}</span>
          <el-button v-if="isMember" size="small" text @click="openPwdDialog">修改密码</el-button>
          <el-button v-if="isMember" size="small" text @click="handleLogout">退出</el-button>
          <el-button v-if="!isMember" size="small" text @click="router.push('/dashboard')">后台</el-button>
        </div>
      </div>
    </header>

    <main class="mall-main">
      <router-view />   <!-- 买家页面渲染在这里 -->
    </main>

    <!-- 手机底部 TabBar（PC 隐藏） -->
    <nav class="tabbar">
      <router-link to="/mall/home">
        <el-icon><HomeFilled /></el-icon><span>首页</span>
      </router-link>
      <router-link to="/mall/cart">
        <el-icon><ShoppingCart /></el-icon><span>购物车</span>
      </router-link>
      <router-link to="/mall/orders">
        <el-icon><List /></el-icon><span>订单</span>
      </router-link>
      <router-link to="/mall/address">
        <el-icon><Location /></el-icon><span>地址</span>
      </router-link>
      <router-link to="/mall/seckill">
        <el-icon><Clock /></el-icon><span>秒杀</span>
      </router-link>
    </nav>

    <!-- 业主自助改密弹窗：成功后后端撤销全部会话，这里清本地并回登录页 -->
    <el-dialog v-model="pwdVisible"
               :title="sessionFlags.mustChangePassword ? '请先修改默认口令' : '修改密码'"
               width="420px"
               :show-close="!sessionFlags.mustChangePassword"
               :close-on-click-modal="!sessionFlags.mustChangePassword"
               :close-on-press-escape="!sessionFlags.mustChangePassword">
      <!-- 强制改密：不可关闭、遮罩点击/ESC 都无效；后端闸门也会拒绝其它业务命令 -->
      <el-alert v-if="sessionFlags.mustChangePassword" type="warning" :closable="false"
                title="当前账号仍在使用默认口令"
                description="请先修改密码，完成后需重新登录；修改前无法使用业务功能。"
                show-icon style="margin-bottom:12px" />
      <el-form label-width="92px">
        <el-form-item label="原密码">
          <el-input v-model="pwdForm.oldPassword" type="password" show-password placeholder="请输入当前密码" />
        </el-form-item>
        <el-form-item label="新密码">
          <el-input v-model="pwdForm.newPassword" type="password" show-password placeholder="6~50 位" />
        </el-form-item>
        <el-form-item label="确认新密码">
          <el-input v-model="pwdForm.confirmPassword" type="password" show-password placeholder="再输一次新密码" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button v-if="!sessionFlags.mustChangePassword" @click="pwdVisible = false">取消</el-button>
        <el-button type="primary" :loading="pwdLoading" @click="submitPwd">确定</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
// 完整版：布局不需要你填。图标用全局注册的 Element Plus 图标组件。
import { reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useUserStore } from '../store/user'
import { memberChangePassword } from '../api/member'
import { sessionFlags } from '../store/sessionFlags'

const router = useRouter()
const userStore = useUserStore()
// 三端隔离：业主端不显示"后台"入口（路由守卫也会挡，这里先藏起来避免无效点击）
const isMember = localStorage.getItem('mall_user_type') === 'member'

// 退出：先调后端 member.logout 拉黑 token，再清本地并回登录页
async function handleLogout() {
  await userStore.logout()
  router.push('/login')
}

// 业主自助改密（与后台"修改密码"同构）
const pwdVisible = ref(false)
const pwdLoading = ref(false)
const pwdForm = reactive({ oldPassword: '', newPassword: '', confirmPassword: '' })
// 【默认口令强制修改】标记为真时自动弹出且不允许关闭；
// immediate 保证刷新页面后（标记从 localStorage 恢复）也立刻弹窗。
watch(() => sessionFlags.mustChangePassword, v => {
  if (v) {
    Object.assign(pwdForm, { oldPassword: '', newPassword: '', confirmPassword: '' })
    pwdVisible.value = true
  }
}, { immediate: true })
function openPwdDialog() {
  Object.assign(pwdForm, { oldPassword: '', newPassword: '', confirmPassword: '' })
  pwdVisible.value = true
}
async function submitPwd() {
  if (!pwdForm.oldPassword) { ElMessage.warning('请输入原密码'); return }
  if (pwdForm.newPassword.length < 6 || pwdForm.newPassword.length > 50) {
    ElMessage.warning('新密码长度需 6~50'); return
  }
  if (pwdForm.newPassword !== pwdForm.confirmPassword) {
    ElMessage.warning('两次输入的新密码不一致'); return
  }
  if (pwdForm.newPassword === pwdForm.oldPassword) {
    ElMessage.warning('新密码不能与原密码相同'); return
  }
  pwdLoading.value = true
  try {
    await memberChangePassword(pwdForm.oldPassword, pwdForm.newPassword)
    pwdVisible.value = false
    ElMessage.success('密码修改成功，请重新登录')
    userStore.clearLocal()
    router.push('/login')
  } catch (e) {
    // 拦截器已提示错误文案，保持弹窗打开
  } finally {
    pwdLoading.value = false
  }
}
</script>

<style scoped>
.mall-layout { min-height: 100vh; background: #f5f7fa; }
.mall-header { background: #fff; box-shadow: 0 1px 4px rgba(0,0,0,.08); position: sticky; top: 0; z-index: 10; }
.header-inner { max-width: 1100px; margin: 0 auto; padding: 0 16px; height: 56px; display: flex; align-items: center; gap: 24px; }
.brand { font-size: 18px; font-weight: 600; color: #f56c6c; cursor: pointer; white-space: nowrap; }
.nav-pc { display: flex; gap: 20px; flex: 1; }
.nav-pc a { color: #303133; text-decoration: none; font-size: 14px; padding: 4px 0; }
.nav-pc a.router-link-active { color: #f56c6c; border-bottom: 2px solid #f56c6c; }
.header-right { display: flex; align-items: center; gap: 8px; }
.nickname { font-size: 13px; color: #606266; }
.mall-main { max-width: 1100px; margin: 0 auto; padding: 16px; padding-bottom: 76px; }
.tabbar { display: none; }

/* 手机端：隐藏顶部导航，显示底部 TabBar */
@media (max-width: 768px) {
  .header-inner { height: 48px; gap: 8px; }
  .nav-pc { display: none; }
  .header-right { margin-left: auto; }
  .nickname { display: none; }
  .mall-main { padding: 12px; padding-bottom: 70px; }
  .tabbar {
    display: flex; position: fixed; bottom: 0; left: 0; right: 0; height: 56px;
    background: #fff; border-top: 1px solid #ebeef5; z-index: 10;
  }
  .tabbar a {
    flex: 1; display: flex; flex-direction: column; align-items: center; justify-content: center;
    color: #909399; text-decoration: none; font-size: 11px; gap: 2px;
  }
  .tabbar a.router-link-active { color: #f56c6c; }
  .tabbar .el-icon { font-size: 20px; }
}
</style>
