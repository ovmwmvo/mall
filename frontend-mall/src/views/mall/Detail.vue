<template>
  <!-- 【第8期 · 商品详情】模板已写好，你填 script setup
       注意：这个页面依赖 goods:detail 接口，后端还没做（缺口）。
       先用 goods:list 的数据顶一下，等后端补完再改成 detail。 -->
  <el-card>
    <div class="detail-wrap">
      <div class="detail-img">{{ goods.name?.charAt(0) || '商' }}</div>
      <div class="detail-info">
        <div class="detail-name">{{ goods.name || '商品详情' }}</div>
        <div class="detail-sub">{{ goods.subtitle }}</div>
        <div class="detail-price">¥{{ goods.price ?? '-' }}</div>
        <div class="detail-stock">库存 {{ goods.stock ?? '-' }}</div>
        <div class="detail-actions">
          <el-input-number v-model="quantity" :min="1" :max="goods.stock || 99" size="large" />
          <el-button type="danger" size="large" @click="handleAdd">加入购物车</el-button>
          <el-button type="primary" size="large" @click="handleBuy">立即购买</el-button>
        </div>
      </div>
    </div>
  </el-card>
</template>

<script setup>
// 【商品详情逻辑】★ 你填
//
// import { ref, onMounted } from 'vue'
// import { useRoute, useRouter } from 'vue-router'
// import { ElMessage } from 'element-plus'
// import { addToCart, createOrder } from '../../api/mall'
//
// const route = useRoute(), router = useRouter()
// const spuId = route.params.id                 -- 路由 /mall/detail/:id 传来的商品 id
// const goods = ref({}), quantity = ref(1)
//
// // 临时方案：后端还没有 goods:detail，从列表里找（先取前 20 条）
// // 等后端补了 getGoods(spuId) 再改成直接查详情。
// async function loadGoods() {
//   const data = await listGoods({ pageNum: 1, pageSize: 20 })
//   goods.value = data.records.find(g => String(g.id) === String(spuId)) || {}
// }
//
// async function handleAdd() {
//   await addToCart(spuId, quantity.value)
//   ElMessage.success('已加入购物车')
// }
// async function handleBuy() {
//   await addToCart(spuId, quantity.value)
//   router.push('/mall/checkout')
// }
//
// onMounted(loadGoods)
//
// TODO: 写 script setup（loadGoods 里还要 import listGoods）
//
import { ref, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { addToCart, getGoods } from '../../api/mall'

const route = useRoute(), router = useRouter()
const spuId = route.params.id                 //-- 路由 /mall/detail/:id 传来的商品 id
const goods = ref({}), quantity = ref(1)

// 后端 goods:detail 已补，直接查详情
async function loadGoods() {
  goods.value = await getGoods(spuId)
}

async function handleAdd() {
  await addToCart(spuId, quantity.value)
  ElMessage.success('已加入购物车')
}
async function handleBuy() {
  await addToCart(spuId, quantity.value)
  router.push('/mall/checkout')
}

onMounted(loadGoods)


</script>

<style scoped>
.detail-wrap { display:flex; gap:24px; }
.detail-img { width:320px; height:320px; display:flex; align-items:center; justify-content:center; background:#f5f7fa; color:#c0c4cc; font-size:80px; border-radius:8px; flex-shrink:0; }
.detail-info { flex:1; padding-top:20px; }
.detail-name { font-size:22px; font-weight:600; }
.detail-sub { color:#909399; margin-top:8px; }
.detail-price { color:#f56c6c; font-size:32px; font-weight:600; margin:16px 0; }
.detail-stock { color:#606266; font-size:13px; }
.detail-actions { margin-top:24px; display:flex; gap:12px; align-items:center; flex-wrap:wrap; }
@media (max-width:768px) { .detail-wrap { flex-direction:column; } .detail-img { width:100%; height:220px; } }
</style>
