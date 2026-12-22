import { createApp } from 'vue'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'
import 'element-plus/dist/index.css'
import * as ElementPlusIconsVue from '@element-plus/icons-vue'
import App from './App.vue'
import router from './router'
import { permission } from './directives/permission'

// 【第 3 步 · 应用装配入口】
// 任务：创建 Vue 应用，装插件，挂载到 index.html 的 #app。
const app = createApp(App)  //创建应用，App 是根组件
app.use(createPinia())                     //装状态管理
app.use(router)                             //装路由
app.use(ElementPlus)                        //装 UI 组件库
// 按钮级权限：v-permission="'权限码'" / v-permission.disable="'权限码'"
app.directive('permission', permission)
for (const [key, component] of Object.entries(ElementPlusIconsVue)){
    app.component(key, component)           //把图标批量注册成全局组件
} //这样模板里任意位置能直接写 <User /> <Lock />，不用每个页面单独 import
app.mount('#app')       //挂载到 index.html 的 div#app，启动
