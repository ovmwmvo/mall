<template>
  <!-- 【第5期 · 商品列表页】模板已写好，你填 script setup -->
  <el-card>
    <template #header>
      <div style="display:flex;justify-content:space-between;align-items:center">
        <span>商品列表</span>
        <div>
          <el-input v-model="query.name" placeholder="搜索商品" style="width:180px;margin-right:8px"
                    clearable @keyup.enter="loadData" />
          <el-button type="primary" @click="loadData">查询</el-button>
          <el-popover placement="bottom" width="400" trigger="click" v-model:visible="cartVisible">
            <template #reference>
              <el-button type="warning">购物车 ({{ cartCount }})</el-button>
            </template>
            <div v-if="cart.length === 0" style="color:#909399;text-align:center;padding:20px">购物车是空的</div>
            <div v-for="item in cart" :key="item.spuId" style="padding:8px 0;border-bottom:1px solid #eee">
              {{ item.name }} × {{ item.quantity }} —— ¥{{ item.price }}
            </div>
            <div style="margin-top:12px;text-align:right">
              <el-button type="primary" size="small" :loading="orderLoading" @click="handleCheckout">
                下单（¥{{ cartTotal }}）
              </el-button>
            </div>
          </el-popover>
        </div>
      </div>
    </template>

    <!-- 商品卡片网格 -->
    <div class="goods-grid">
      <el-card v-for="g in goods" :key="g.id" shadow="hover" class="goods-card">
        <div class="goods-name">{{ g.name }}</div>
        <div class="goods-sub">{{ g.subtitle }}</div>
        <div class="goods-price">¥{{ g.price }}</div>
        <div class="goods-stock">库存 {{ g.stock }}</div>
        <div style="margin-top:12px;display:flex;gap:8px">
          <el-input-number v-model="quantities[g.id]" :min="1" :max="g.stock" size="small" style="width:110px" />
          <el-button type="primary" size="small" @click="handleAdd(g)">加入购物车</el-button>
        </div>
      </el-card>
    </div>
    <el-empty v-if="goods.length === 0" description="没有商品" />

    <el-pagination style="margin-top:16px;justify-content:flex-end"
                   layout="total, prev, pager, next" :total="total"
                   v-model:current-page="query.pageNum" v-model:page-size="query.pageSize"
                   @current-change="loadData" />
  </el-card>
</template>

<script setup>
// 【第5期 · 商品页逻辑】★ 你填这部分
//
// import { ref, reactive, computed, onMounted } from 'vue'
// import { useRouter } from 'vue-router'
// import { ElMessage } from 'element-plus'
// import { listGoods, addToCart, listCart, createOrder } from '../../api/trade'
//
// 状态：
//   const goods = ref([]), total = ref(0)
//   const query = reactive({ name: '', pageNum: 1, pageSize: 10 })
//   const quantities = reactive({})     -- 每个商品的加购数量，key 是商品 id，如 quantities[1] = 2
//   const cart = ref([]), cartVisible = ref(false), orderLoading = ref(false)
//   const router = useRouter()
//
// 计算属性（computed = 依赖数据自动重算的值）：
//   const cartCount = computed(() => cart.value.reduce((sum, i) => sum + i.quantity, 0))
//   const cartTotal = computed(() => cart.value.reduce((sum, i) => sum + i.price * i.quantity, 0).toFixed(2))
//
// 方法：
//   async function loadData() {
//     const data = await listGoods(query)
//     goods.value = data.records
//     total.value = data.total
//     data.records.forEach(g => { if (!quantities[g.id]) quantities[g.id] = 1 })  -- 初始化每个商品的数量
//   }
//
//   async function loadCart() { cart.value = await listCart() }
//
//   async function handleAdd(g) {
//     await addToCart(g.id, quantities[g.id])
//     ElMessage.success(`已加入 ${quantities[g.id]} 件 ${g.name}`)
//     loadCart()                        -- 刷新购物车数字
//   }
//
//   async function handleCheckout() {
//     if (cart.value.length === 0) { ElMessage.warning('购物车是空的'); return }
//     orderLoading.value = true
//     try {
//       await createOrder()
//       ElMessage.success('下单成功')
//       cartVisible.value = false
//       loadCart()
//       router.push('/order/list')      -- 跳订单页
//     } finally { orderLoading.value = false }
//   }
//
//   onMounted(() => { loadData(); loadCart() })
//
// 关键概念：
//   - computed：自动重算的"派生值"，购物车件数和总价随 cart 变化自动更新；
//   - quantities[g.id]：用对象当 Map，key 是动态的商品 id；
//   - Vue 里金额展示用 .toFixed(2) 保留两位小数。
//
// TODO: 写 script setup 部分
import {computed, onMounted, reactive, ref} from "vue";
import {useRouter} from "vue-router";
import {addToCart, createOrder, listCart, listGoods} from "../../api/trade.js";
import {ElMessage} from "element-plus";


const goods = ref([]),total = ref(0);
const query = reactive({name:'', pageNum:1, pageSize:10});
const quantities = reactive({})
const cart = ref([]),cartVisible=ref(false),orderLoading=ref(false);
const router = useRouter();

const cartCount = computed(() => cart.value.reduce((sum,i)=>sum+i.quantity,0))
const cartTotal = computed(() => cart.value.reduce((sum,i)=>sum+i.quantity*i.price,0).toFixed(2))

async function loadData() {
  const data = await listGoods(query)
  goods.value = data.records
  total.value = data.total
  data.records.forEach(g=>{if(!quantities[g.id]) quantities[g.id]=1})
}
async function loadCart(){ cart.value = await listCart()}
async function handleAdd(g){
  await addToCart(g.id, quantities[g.id]);
  ElMessage.success(`已加入${quantities[g.id]}件${g.name}`)
  loadCart()
}
async function handleCheckout() {
  if (cart.value.length === 0) {
    ElMessage.warning('购物车是空的');
    return;
  }
  orderLoading.value = true
  try {
    await createOrder()
    ElMessage.success('下单成功')
    cartVisible.value = false
    loadCart()
    router.push('/order/list')
  } finally {
    orderLoading.value = false
  }
}
onMounted(()=>{loadData();loadCart()})

</script>

<style scoped>
.goods-grid { display:grid; grid-template-columns:repeat(auto-fill,minmax(240px,1fr)); gap:16px; }
.goods-card { text-align:left; }
.goods-name { font-size:16px; font-weight:600; }
.goods-sub { color:#909399; font-size:12px; margin:6px 0; }
.goods-price { color:#f56c6c; font-size:18px; font-weight:600; }
.goods-stock { color:#606266; font-size:12px; margin-top:4px; }
</style>
