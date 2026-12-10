<template>
  <!-- 【第8期 · 确认下单】模板已写好，你填 script setup -->
  <el-card>
    <template #header><span>确认订单</span></template>

    <!-- 收货地址：默认地址预选，可切换；没有地址就引导去添加 -->
    <div class="addr-section">
      <div class="addr-title">
        收货地址
        <router-link class="addr-manage" to="/mall/address">管理地址</router-link>
      </div>
      <el-empty v-if="!addresses.length" description="还没有收货地址" :image-size="60">
        <el-button type="danger" size="small" @click="router.push('/mall/address')">去添加地址</el-button>
      </el-empty>
      <div v-else class="addr-list">
        <div v-for="a in addresses" :key="a.id"
             class="addr-item" :class="{ selected: selectedId === a.id }"
             @click="selectedId = a.id">
          <div class="addr-line">
            <span class="receiver">{{ a.receiver }}</span>
            <span class="phone">{{ a.phone }}</span>
            <el-tag v-if="a.isDefault === 1" type="danger" size="small">默认</el-tag>
          </div>
          <div class="addr-text">{{ a.province }} {{ a.city }} {{ a.district }} {{ a.detail }}</div>
        </div>
      </div>
    </div>

    <div v-for="item in cart" :key="item.spuId" class="checkout-item">
      <span>{{ item.name }} × {{ item.quantity }}</span>
      <span>¥{{ (Number(item.price) * item.quantity).toFixed(2) }}</span>
    </div>
    <el-empty v-if="!cart.length" description="购物车是空的" />
    <div class="checkout-total">应付：<span class="price">¥{{ totalPrice }}</span></div>
    <div style="margin-top:16px;text-align:right">
      <el-button type="danger" size="large" :loading="submitting"
                 :disabled="!cart.length || !selectedId" @click="handleSubmit">
        提交订单
      </el-button>
    </div>
  </el-card>
</template>

<script setup>
// 【下单逻辑】★ 你填
//
// import { ref, computed, onMounted } from 'vue'
// import { useRouter } from 'vue-router'
// import { ElMessage } from 'element-plus'
// import { listCart, createOrder } from '../../api/mall'
//
// const router = useRouter()
// const cart = ref([]), submitting = ref(false)
// const totalPrice = computed(() =>
//   cart.value.reduce((sum, i) => sum + Number(i.price) * i.quantity, 0).toFixed(2))
//
// async function loadCart() { cart.value = await listCart() }
//
// async function handleSubmit() {
//   submitting.value = true
//   try {
//     const order = await createOrder()
//     ElMessage.success('下单成功')
//     router.push('/mall/orders')          -- 跳我的订单页
//   } finally { submitting.value = false }
// }
//
// onMounted(loadCart)
//
// 关键：下单后端 OrderCreateCmd 会清购物车 + 扣库存 + 建订单（@Transactional）。
//
// TODO: 写 script setup
import { ref, computed, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { listCart, createOrder } from '../../api/mall'
import { listAddress } from '../../api/address'

const router = useRouter()
const cart = ref([]), submitting = ref(false)
const addresses = ref([]), selectedId = ref(null)
const totalPrice = computed(() =>
  cart.value.reduce((sum, i) => sum + Number(i.price) * i.quantity, 0).toFixed(2))

async function loadCart() { cart.value = await listCart() }

// 地址列表按后端排序（默认最前），进来预选第一条
async function loadAddresses() {
  addresses.value = await listAddress()
  if (addresses.value.length) selectedId.value = addresses.value[0].id
}

async function handleSubmit() {
  submitting.value = true
  try {
    const order = await createOrder(selectedId.value)   // 带地址 id，后端校验归属+落快照
    ElMessage.success('下单成功')
    router.push('/mall/orders')          //-- 跳我的订单页
  } finally { submitting.value = false }
}

onMounted(() => { loadCart(); loadAddresses() })
</script>

<style scoped>
.checkout-item { display:flex; justify-content:space-between; padding:10px 0; border-bottom:1px solid #ebeef5; font-size:14px; }
.checkout-total { margin-top:16px; text-align:right; font-size:16px; }
.price { color:#f56c6c; font-weight:600; font-size:20px; }

.addr-section { border-bottom:1px solid #ebeef5; padding-bottom:12px; margin-bottom:12px; }
.addr-title { font-size:14px; font-weight:500; margin-bottom:8px; }
.addr-manage { float:right; font-size:12px; color:#909399; text-decoration:none; }
.addr-list { display:grid; grid-template-columns:repeat(auto-fill, minmax(240px, 1fr)); gap:8px; }
.addr-item { border:1px solid #ebeef5; border-radius:8px; padding:10px; cursor:pointer; }
.addr-item.selected { border-color:#f56c6c; background:#fef0f0; }
.addr-line { display:flex; align-items:center; gap:8px; }
.receiver { font-weight:600; }
.phone { color:#606266; font-size:13px; }
.addr-text { margin-top:4px; font-size:13px; color:#303133; }
</style>
