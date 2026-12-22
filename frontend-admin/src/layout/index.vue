<template>
  <!-- 【第 3 步 · 主布局】左侧菜单 + 顶栏 + 内容区 -->
  <el-container class="layout">
    <el-aside width="220px" class="aside">
      <div class="logo">mall-pro 陪练项目</div>
      <!-- TODO: 写 el-menu
           :default-active="route.path"   -- 当前路径高亮
           router                         -- index 当路由路径用，点菜单就跳转
           每项 el-menu-item 的 index="/xxx"，
           需要权限的项加 v-if="userStore.hasPermission('权限码')"
           菜单项：首页 /dashboard、用户管理 /system/user、角色管理 /system/role、
                   商品列表 /goods/list、订单列表 /order/list、秒杀配置 /seckill/config
           图标用全局注册的组件：<el-icon><User /></el-icon> 这种写法 -->
      <el-menu :default-active="route.path" router
      background-color="#1d2939" text-color="#cbd5e1" active-text-color="#ffffff">
        <el-menu-item index="/dashboard">
          <el-icon><DataBoard /></el-icon><span>首页</span>
        </el-menu-item>
        <el-menu-item index="/system/user" v-if="userStore.hasPermission('system:user:list')">
          <el-icon><DataBoard /></el-icon><span>用户管理</span>
        </el-menu-item>
        <el-menu-item index="/system/role" v-if="userStore.hasPermission('system:role:list')">
          <el-icon><DataBoard /></el-icon><span>角色管理</span>
        </el-menu-item>
        <el-menu-item index="/system/menu" v-if="userStore.hasPermission('system:menu:list')">
          <el-icon><DataBoard /></el-icon><span>菜单管理</span>
        </el-menu-item>
        <el-menu-item index="/system/tenant" v-if="userStore.hasPermission('system:tenant:list')">
          <el-icon><DataBoard /></el-icon><span>租户管理</span>
        </el-menu-item>
        <el-menu-item index="/system/audit" v-if="userStore.hasPermission('system:audit:list')">
          <el-icon><DataBoard /></el-icon><span>审计日志</span>
        </el-menu-item>
        <el-menu-item index="/goods/list" v-if="userStore.hasPermission('goods:list')">
          <el-icon><DataBoard /></el-icon><span>商品列表</span>
        </el-menu-item>
        <el-menu-item index="/order/list" v-if="userStore.hasPermission('order:list')">
          <el-icon><DataBoard /></el-icon><span>订单列表</span>
        </el-menu-item>
        <el-menu-item index="/seckill/config" v-if="userStore.hasPermission('seckill:config:list')">
          <el-icon><DataBoard /></el-icon><span>秒杀配置</span>
        </el-menu-item>
      </el-menu>

    </el-aside>
    <el-container>
      <el-header class="header">
        <!-- TODO: 标题读 route.meta.title；右侧显示租户ID、昵称、退出按钮 -->
        <span class="title">{{route.meta.title || '首页'}}</span>
        <div class="user-info">
          <el-tag size="small" type="info">租户{{userStore.info?.tenantId ?? '-'}}</el-tag>
          <span>{{userStore.info?.nickname || '用户'}}</span>
          <el-button size="small" @click="openPwdDialog">修改密码</el-button>
          <el-button size="small" @click="logout">退出</el-button>
        </div>
      </el-header>
      <el-main class="main">
        <!-- TODO: 第二个路由出口，子页面渲染在这里 -->
        <router-view />
      </el-main>
    </el-container>

    <!-- 自助改密弹窗：成功后后端撤销全部会话，这里清本地并回登录页 -->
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
  </el-container>
</template>

<script setup>
import {useRoute,useRouter}from 'vue-router'
import {useUserStore} from "../store/user.js";
import {onMounted,reactive,ref,watch}from 'vue'
import {ElMessage} from 'element-plus'
import {changePassword} from '../api/auth'
import { sessionFlags } from '../store/sessionFlags'
import {DataBoard} from "@element-plus/icons-vue";
const route = useRoute();
const router = useRouter();
const userStore = useUserStore();
onMounted(()=> {if(!userStore.info) userStore.restore()})//挂载时恢复登录态
async function logout() {
  await userStore.logout();   // 先调后端 auth.logout 拉黑 token，再清本地
  router.push('/login')
}

// 自助改密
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
    await changePassword(pwdForm.oldPassword, pwdForm.newPassword)
    pwdVisible.value = false
    ElMessage.success('密码修改成功，请重新登录')
    userStore.clearLocal()      // 后端已 revokeAll，本地直接清掉，不再调登出
    router.push('/login')
  } catch (e) {
    // 拦截器已弹出后端错误文案（原密码不正确等），保持弹窗打开让用户修改
  } finally {
    pwdLoading.value = false
  }
}
</script>

<style scoped>
.layout { height:100vh; }
.aside { background:#1d2939; }
.logo { height:60px; line-height:60px; text-align:center; color:#fff; font-size:16px; font-weight:600;
  border-bottom:1px solid #2d3a4b; }
.header { background:#fff; display:flex; align-items:center; justify-content:space-between;
  box-shadow:0 1px 4px rgba(0,0,0,.08); }
.title { font-size:16px; font-weight:500; }
.user-info { display:flex; align-items:center; gap:12px; }
.main { background:#f5f7fa; padding:20px; }
</style>
