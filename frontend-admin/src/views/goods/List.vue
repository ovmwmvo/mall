<template>
  <!-- 【第5期 · 商品列表页】含商品浏览/加购与后台商品维护（新增/编辑/上下架/ES 重建） -->
  <el-card>
    <template #header>
      <div style="display:flex;justify-content:space-between;align-items:center">
        <span>商品列表</span>
        <div>
          <el-input v-model="query.name" placeholder="搜索商品" style="width:180px;margin-right:8px"
                    clearable @keyup.enter="loadData" />
          <el-radio-group v-model="query.status" size="default" style="margin:0 8px" @change="loadData">
            <el-radio-button value="1">上架</el-radio-button>
            <el-radio-button value="0">下架</el-radio-button>
            <el-radio-button value="all">全部</el-radio-button>
          </el-radio-group>
          <el-button type="primary" v-permission="'goods:list'" @click="loadData">查询</el-button>
          <el-button v-permission="'goods:list'" @click="openCreate">新增商品</el-button>
          <el-button v-permission="'goods:list'" :loading="syncLoading" @click="handleSyncIndex">重建 ES 索引</el-button>
          <el-button :type="autoRefresh ? 'success' : 'default'" v-permission="'goods:list'" @click="toggleAutoRefresh">
            自动刷新{{ autoRefresh ? '：开' : '：关' }}
          </el-button>
          <el-popover placement="bottom" width="400" trigger="click" v-model:visible="cartVisible">
            <template #reference>
              <el-button type="warning" v-permission.disable="'goods:list'">购物车 ({{ cartCount }})</el-button>
            </template>
            <div v-if="cart.length === 0" style="color:#909399;text-align:center;padding:20px">购物车是空的</div>
            <div v-for="item in cart" :key="item.spuId" style="padding:8px 0;border-bottom:1px solid #eee">
              {{ item.name }} × {{ item.quantity }} —— ¥{{ item.price }}
            </div>
            <div style="margin-top:12px;text-align:right">
              <el-button type="primary" size="small" v-permission.disable="'goods:list'" :loading="orderLoading" @click="handleCheckout">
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
        <div class="goods-name">{{ g.name }} <el-tag v-if="g.status === 0" size="small" type="info">已下架</el-tag></div>
        <div class="goods-sub">{{ g.subtitle }}</div>
        <div class="goods-price">¥{{ g.price }}</div>
        <div class="goods-stock">库存 {{ g.stock }} · 分类 {{ g.categoryId }}</div>
        <div style="margin-top:12px;display:flex;gap:8px;align-items:center;flex-wrap:wrap">
          <template v-if="g.status === 1">
            <el-input-number v-model="quantities[g.id]" :min="1" :max="Math.max(1, g.stock)" size="small" style="width:110px" />
            <el-button type="primary" size="small" v-permission.disable="'goods:list'" @click="handleAdd(g)">加入购物车</el-button>
          </template>
          <el-button size="small" v-permission="'goods:list'" @click="openEdit(g)">编辑</el-button>
          <el-button size="small" :type="g.status === 1 ? 'danger' : 'success'" plain v-permission="'goods:list'" @click="handleToggleStatus(g)">
            {{ g.status === 1 ? '下架' : '上架' }}
          </el-button>
        </div>
      </el-card>
    </div>
    <el-empty v-if="goods.length === 0" description="没有上架商品" />

    <el-pagination style="margin-top:16px;justify-content:flex-end"
                   layout="total, prev, pager, next" :total="total"
                   v-model:current-page="query.pageNum" v-model:page-size="query.pageSize"
                   @current-change="loadData" />

    <!-- 新增 / 编辑商品弹窗 -->
    <el-dialog v-model="dialogVisible" :title="form.id ? '编辑商品' : '新增商品'" width="480px">
      <el-form label-width="80px">
        <el-form-item label="商品名称" required>
          <el-input v-model="form.name" placeholder="必填，支持 ES 中文分词搜索" maxlength="60" />
        </el-form-item>
        <el-form-item label="副标题">
          <el-input v-model="form.subtitle" placeholder="如：降噪蓝牙" maxlength="120" />
        </el-form-item>
        <el-form-item label="价格">
          <el-input-number v-model="form.price" :min="0" :precision="2" style="width:100%" />
        </el-form-item>
        <el-form-item label="库存">
          <el-input-number v-model="form.stock" :min="0" style="width:100%" />
        </el-form-item>
        <el-form-item label="分类 ID">
          <el-input-number v-model="form.categoryId" :min="1" style="width:100%" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saveLoading" @click="handleSave">保存</el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup>
// 【第5期 · 商品页逻辑】★ 你填这部分
// 关键概念：
//   - computed：自动重算的"派生值"，购物车件数和总价随 cart 变化自动更新；
//   - quantities[g.id]：用对象当 Map，key 是动态的商品 id；
//   - Vue 里金额展示用 .toFixed(2) 保留两位小数。
import {computed, onMounted, onUnmounted, reactive, ref} from "vue";
import {useRouter} from "vue-router";
import {addToCart, createOrder, listAdminGoods, listCart, saveGoods, syncGoodsIndex} from "../../api/trade.js";
import {ElMessage} from "element-plus";
const goods = ref([]),total = ref(0);
const query = reactive({name:'', pageNum:1, pageSize:10, status:'1'});
const quantities = reactive({})
const cart = ref([]),cartVisible=ref(false),orderLoading=ref(false);
const router = useRouter();

const dialogVisible = ref(false), saveLoading = ref(false), syncLoading = ref(false);
const form = reactive({id: null, name: '', subtitle: '', price: 0, stock: 0, categoryId: 1});

const cartCount = computed(() => cart.value.reduce((sum,i)=>sum+i.quantity,0))
const cartTotal = computed(() => cart.value.reduce((sum,i)=>sum+i.quantity*i.price,0).toFixed(2))

async function loadData() {
  const data = await listAdminGoods(query)
  goods.value = data.records
  total.value = data.total
  data.records.forEach(g=>{if(!quantities[g.id]) quantities[g.id]=1})
}
// ES 索引由 job-server 异步同步：支持手动开关自动刷新（每 1.5s 静默拉一次），
// 写入/重建后临时自动轮询若干轮，同步完成即停，不必死等固定延时。
const autoRefresh = ref(false)
let refreshTimer = null, autoLeft = 0
function stopAutoRefresh() {
  autoRefresh.value = false
  if (refreshTimer) { clearInterval(refreshTimer); refreshTimer = null }
}
function startAutoRefresh(rounds = 0) {
  if (refreshTimer) clearInterval(refreshTimer)
  autoRefresh.value = true
  autoLeft = rounds
  refreshTimer = setInterval(() => {
    loadData()
    if (autoLeft > 0 && --autoLeft <= 0) stopAutoRefresh()
  }, 1500)
}
function toggleAutoRefresh() { autoRefresh.value ? stopAutoRefresh() : startAutoRefresh() }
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
function openCreate() {
  Object.assign(form, {id: null, name: '', subtitle: '', price: 0, stock: 0, categoryId: 1})
  dialogVisible.value = true
}
function openEdit(g) {
  Object.assign(form, {id: g.id, name: g.name, subtitle: g.subtitle || '',
    price: Number(g.price), stock: Number(g.stock), categoryId: Number(g.categoryId || 1)})
  dialogVisible.value = true
}
async function handleSave() {
  if (!form.name || !form.name.trim()) {
    ElMessage.warning('请填写商品名称')
    return
  }
  const params = {
    name: form.name.trim(), subtitle: form.subtitle || '',
    price: String(form.price), stock: String(form.stock), categoryId: String(form.categoryId)
  }
  if (form.id) params.id = String(form.id)
  saveLoading.value = true
  try {
    await saveGoods(params)
    ElMessage.success('已保存，ES 索引同步中')
    dialogVisible.value = false
    startAutoRefresh(3)
  } finally {
    saveLoading.value = false
  }
}
// 上架 / 下架：goods:save 的 name 为必填，必须带上；切到「下架/全部」筛选即可重新管理
async function handleToggleStatus(g) {
  const next = g.status === 1 ? '0' : '1'
  await saveGoods({id: String(g.id), name: g.name, status: next})
  ElMessage.success(`已${next === '0' ? '下架' : '上架'}「${g.name}」，ES 索引同步中`)
  startAutoRefresh(3)
}
async function handleSyncIndex() {
  syncLoading.value = true
  try {
    await syncGoodsIndex()
    ElMessage.success('全量重建已触发，已开启自动刷新')
    startAutoRefresh(5)
  } finally {
    syncLoading.value = false
  }
}
onMounted(()=>{loadData();loadCart()})
onUnmounted(stopAutoRefresh)

</script>

<style scoped>
.goods-grid { display:grid; grid-template-columns:repeat(auto-fill,minmax(240px,1fr)); gap:16px; }
.goods-card { text-align:left; }
.goods-name { font-size:16px; font-weight:600; }
.goods-sub { color:#909399; font-size:12px; margin:6px 0; }
.goods-price { color:#f56c6c; font-size:18px; font-weight:600; }
.goods-stock { color:#606266; font-size:12px; margin-top:4px; }
</style>
