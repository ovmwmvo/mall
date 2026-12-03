<template>
  <!-- 【第 3 步 · 根组件】任务：只放一个路由出口，让路由决定渲染什么页面 -->
  <!-- TODO: 写一个 <router-view /> -->
  <router-view />
</template>

<script setup>
// 这里不需要写任何逻辑。App.vue 是空壳，页面切换全靠上面的路由出口。
</script>

<style>
* { box-sizing: border-box; }
body { margin: 0; font-family: -apple-system, "Segoe UI", "Microsoft YaHei", sans-serif; }
</style>
