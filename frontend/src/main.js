import { createApp } from 'vue'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'
import 'element-plus/dist/index.css'
import * as ElementPlusIconsVue from '@element-plus/icons-vue'
import App from './App.vue'
import router from './router'

// 【第 3 步 · 应用装配入口】
// 任务：创建 Vue 应用，装插件，挂载到 index.html 的 #app。
//
// 提示（顺序有讲究，use 必须在 mount 之前）：
//   1. const app = createApp(App)       -- 创建应用，App 是根组件
//   2. app.use(createPinia())           -- 装状态管理
//   3. app.use(router)                  -- 装路由
//   4. app.use(ElementPlus)             -- 装 UI 组件库
//   5. for (const [key, component] of Object.entries(ElementPlusIconsVue)) {
//        app.component(key, component)  -- 把图标批量注册成全局组件
//      }
//      这样模板里任意位置能直接写 <User /> <Lock />，不用每个页面单独 import
//   6. app.mount('#app')                -- 挂载到 index.html 的 div#app，启动
//
// 注意：import 'element-plus/dist/index.css' 是副作用导入（没有 from），
// 不写这行组件有结构没样式。
//
// IDEA 灰色的 ": App<Element>"、": string"、"rootContainer:" 是内联类型提示，不是代码。
//
// TODO: 在下面写你的装配代码
const app = createApp(App)
app.use(createPinia())
app.use(router)
app.use(ElementPlus)
for (const [key, component] of Object.entries(ElementPlusIconsVue)){
    app.component(key, component)
}
app.mount('#app')
