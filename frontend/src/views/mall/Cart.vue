<template>
  <!-- 【第8期 · 购物车】模板已写好，你填 script setup -->
  <el-card>
    <template #header>
      <div style="display:flex;justify-content:space-between;align-items:center">
        <span>购物车</span>
        <el-button type="primary" size="small" :disabled="!cart.length" @click="router.push('/mall/checkout')">
          去结算
        </el-button>
      </div>
    </template>

    <el-empty v-if="!cart.length" description="购物车是空的" />
    <div v-for="item in cart" :key="item.spuId" class="cart-item">
      <div class="cart-img">{{ item.name?.charAt(0) }}</div>
      <div class="cart-info">
        <div class="cart-name">{{ item.name }}</div>
        <div class="cart-sub">{{ item.subtitle }}</div>
        <div class="cart-bottom">
          <span class="price">¥{{ item.price }}</span>
          <!-- 数量：改数量接口后端还没做，先做成只读展示 + 删按钮 -->
          <span class="qty">× {{ item.quantity }}</span>
          <el-button size="small" type="danger" plain :disabled="!canRemove" @click="handleRemove(item)">删除</el-button>
        </div>
      </div>
    </div>

    <div v-if="cart.length" class="total-bar">
      合计：<span class="price">¥{{ totalPrice }}</span>
    </div>
  </el-card>
</template>

<script setup>
// 【购物车逻辑】★ 你填
//
// import { ref, computed, onMounted } from 'vue'
// import { useRouter } from 'vue-router'
// import { ElMessage } from 'element-plus'
// import { listCart, removeFromCart } from '../../api/mall'
//
// const router = useRouter()
// const cart = ref([])
// const canRemove = false   // 后端 cart:remove 还没做，先禁用删除按钮（等后端补完改 true）
//
// const totalPrice = computed(() =>
//   cart.value.reduce((sum, i) => sum + Number(i.price) * i.quantity, 0).toFixed(2))
//
// async function loadCart() { cart.value = await listCart() }
//
// async function handleRemove(item) {
//   await removeFromCart(item.id)
//   ElMessage.success('已删除')
//   loadCart()
// }
//
// onMounted(loadCart)
//
// 关键：购物车项有 id（trade_cart.id）和 spuId 两个 id——
// 删购物车项要用 cart.id，不是 spuId。
//
// TODO: 写 script setup（removeFromCart 先注释掉，等后端补）
import { ref, computed, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { listCart, removeFromCart } from '../../api/mall'

const router = useRouter()
const cart = ref([])
const canRemove = true    // 后端 cart:remove 已补，启用删除按钮

const totalPrice = computed(() =>
  cart.value.reduce((sum, i) => sum + Number(i.price) * i.quantity, 0).toFixed(2))

async function loadCart() { cart.value = await listCart() }

async function handleRemove(item) {
  await removeFromCart(item.id)
  ElMessage.success('已删除')
  loadCart()
}

onMounted(loadCart)

</script>

<style scoped>
.cart-item { display:flex; gap:12px; padding:12px 0; border-bottom:1px solid #ebeef5; }
.cart-img { width:70px; height:70px; flex-shrink:0; display:flex; align-items:center; justify-content:center; background:#f5f7fa; color:#c0c4cc; font-size:28px; border-radius:6px; }
.cart-info { flex:1; }
.cart-name { font-size:14px; font-weight:500; }
.cart-sub { font-size:12px; color:#909399; }
.cart-bottom { margin-top:8px; display:flex; align-items:center; gap:12px; }
.price { color:#f56c6c; font-size:16px; font-weight:600; }
.qty { color:#606266; }
.total-bar { margin-top:16px; text-align:right; font-size:15px; }
</style>
