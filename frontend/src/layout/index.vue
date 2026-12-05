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
          <el-button size="small" @click="logout">退出</el-button>
        </div>
      </el-header>
      <el-main class="main">
        <!-- TODO: 第二个路由出口，子页面渲染在这里 -->
        <router-view />
      </el-main>
    </el-container>
  </el-container>
</template>

<script setup>
// 提示：
//   import { useRoute, useRouter } from 'vue-router'
//   import { useUserStore } from '../store/user'
//   import { onMounted } from 'vue'
//   const route = useRoute(); const router = useRouter(); const userStore = useUserStore()
//   onMounted(() => { if (!userStore.info) userStore.restore() })   -- 挂载时恢复登录态
//   function logout() { userStore.logout(); router.push('/login') }
//
// TODO: 写 script setup 部分
import {useRoute,useRouter}from 'vue-router'
import {useUserStore} from "../store/user.js";
import {onMounted}from 'vue'
import {DataBoard} from "@element-plus/icons-vue";
const route = useRoute();
const router = useRouter();
const userStore = useUserStore();
onMounted(()=> {if(!userStore.info) userStore.restore()})
function logout() {
  userStore.logout();
  router.push('/login')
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
