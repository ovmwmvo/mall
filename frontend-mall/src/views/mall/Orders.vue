<template>
  <!-- 【第8期 · 我的订单】模板已写好，你填 script setup -->
  <el-card>
    <template #header><span>我的订单</span></template>
    <el-empty v-if="!orders.length" description="还没有订单" />
    <div v-for="o in orders" :key="o.id" class="order-card">
      <div class="order-head">
        <span class="order-no">{{ o.orderNo }}</span>
        <el-tag :type="stateTag(o.state)" size="small">{{ stateText(o.state) }}</el-tag>
      </div>
      <div class="order-body">
        <span>金额：<b class="price">¥{{ o.totalAmount }}</b></span>
        <span class="order-time">{{ o.createdAt }}</span>
      </div>
      <div class="order-actions">
        <el-button v-if="o.state === '1000'" type="danger" size="small" @click="handlePay(o)">去支付</el-button>
        <el-button v-if="o.state === '1000'" size="small" @click="handleCancel(o)">取消</el-button>
        <el-button size="small" text @click="showDetail(o)">查看详情</el-button>
      </div>
    </div>
    <el-pagination style="margin-top:16px;justify-content:center"
                   layout="prev, pager, next" :total="total" :page-size="10"
                   v-model:current-page="pageNum" @current-change="loadData" />

    <!-- 订单明细弹窗 -->
    <el-dialog v-model="detailVisible" title="订单明细" width="90%">
      <!-- 收货信息快照：下单时落库，地址后来改删不影响这里 -->
      <div v-if="current && current.receiver" class="addr-snapshot">
        <span class="label">收货信息</span>
        <span>{{ current.receiver }}（{{ current.phone }}）{{ current.addressDetail }}</span>
        <el-button v-if="canEditAddress" size="small" text type="primary"
                   style="float:right" @click="openAddrPicker">修改</el-button>
      </div>
      <!-- 没挂地址的订单（秒杀单等），未发货前可以补一个 -->
      <div v-else-if="current && canEditAddress" class="addr-snapshot" style="text-align:center">
        <el-button size="small" type="primary" plain @click="openAddrPicker">补收货地址</el-button>
      </div>
      <el-table :data="items" border size="small">
        <el-table-column prop="spuName" label="商品" />
        <el-table-column prop="price" label="单价" width="80" />
        <el-table-column prop="quantity" label="数量" width="60" />
      </el-table>
    </el-dialog>

    <!-- 选地址弹窗：改/补订单收货地址 -->
    <el-dialog v-model="addrPickerVisible" title="选择收货地址" width="90%">
      <el-empty v-if="!addrOptions.length" description="还没有收货地址">
        <el-button type="danger" size="small" @click="router.push('/mall/address')">去添加地址</el-button>
      </el-empty>
      <div v-else class="addr-list">
        <div v-for="a in addrOptions" :key="a.id"
             class="addr-item" :class="{ selected: pickedAddressId === a.id }"
             @click="pickedAddressId = a.id">
          <div class="addr-line">
            <span class="receiver">{{ a.receiver }}</span>
            <span class="phone">{{ a.phone }}</span>
            <el-tag v-if="a.isDefault === 1" type="danger" size="small">默认</el-tag>
          </div>
          <div class="addr-text">{{ a.province }} {{ a.city }} {{ a.district }} {{ a.detail }}</div>
        </div>
      </div>
      <template #footer>
        <el-button @click="addrPickerVisible = false">取消</el-button>
        <el-button type="danger" :disabled="!pickedAddressId" :loading="savingAddr"
                   @click="handleUpdateAddress">保存</el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup>
// 【我的订单逻辑】★ 你填（照 order/List.vue 抄）
//
// import { ref, onMounted } from 'vue'
// import { ElMessage } from 'element-plus'
// import { listOrders, orderDetail, payOrder, cancelOrder } from '../../api/mall'
//
// const orders = ref([]), total = ref(0), pageNum = ref(1)
// const detailVisible = ref(false), items = ref([])
//
// const STATE_MAP = {
//   '1000': { text: '待支付', tag: 'warning' },
//   '2000': { text: '已支付', tag: 'success' },
//   '3000': { text: '已发货', tag: 'primary' },
//   '4000': { text: '已完成', tag: 'info' },
//   '5000': { text: '已取消', tag: 'danger' }
// }
// function stateText(s) { return (STATE_MAP[s] || {}).text || '未知' }
// function stateTag(s) { return (STATE_MAP[s] || {}).tag || 'info' }
//
// async function loadData() {
//   const data = await listOrders({ pageNum: pageNum.value, pageSize: 10 })
//   orders.value = data.records
//   total.value = data.total
// }
// async function handlePay(o) { await payOrder(o.id); ElMessage.success('支付成功'); loadData() }
// async function handleCancel(o) { await cancelOrder(o.id); ElMessage.success('已取消'); loadData() }
// async function showDetail(o) { items.value = await orderDetail(o.id); detailVisible.value = true }
//
// onMounted(loadData)
//
// TODO: 写 script setup
import { ref, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { listOrders, orderDetail, payOrder, cancelOrder, updateOrderAddress } from '../../api/mall'
import { listAddress } from '../../api/address'

const router = useRouter()
const orders = ref([]), total = ref(0), pageNum = ref(1)
const detailVisible = ref(false), items = ref([]), current = ref(null)

// 改/补订单收货地址：只有未发货（待支付/已支付）能改
const canEditAddress = ref(false)
const addrPickerVisible = ref(false), addrOptions = ref([])
const pickedAddressId = ref(null), savingAddr = ref(false)

const STATE_MAP = {
  '1000': { text: '待支付', tag: 'warning' },
  '2000': { text: '已支付', tag: 'success' },
  '3000': { text: '已发货', tag: 'primary' },
  '4000': { text: '已完成', tag: 'info' },
  '5000': { text: '已取消', tag: 'danger' }
}
function stateText(s) { return (STATE_MAP[s] || {}).text || '未知' }
function stateTag(s) { return (STATE_MAP[s] || {}).tag || 'info' }

async function loadData() {
  const data = await listOrders({ pageNum: pageNum.value, pageSize: 10 })
  orders.value = data.records
  total.value = data.total
}
async function handlePay(o) { await payOrder(o.id); ElMessage.success('支付成功'); loadData() }
async function handleCancel(o) { await cancelOrder(o.id); ElMessage.success('已取消'); loadData() }
async function showDetail(o) {
  current.value = o                    // 留着展示收货信息快照
  canEditAddress.value = o.state === '1000' || o.state === '2000'
  items.value = await orderDetail(o.id)
  detailVisible.value = true
}

// 打开选地址弹窗：默认地址预选
async function openAddrPicker() {
  addrOptions.value = await listAddress()
  pickedAddressId.value = addrOptions.value.length
    ? (addrOptions.value.find(a => a.isDefault === 1) || addrOptions.value[0]).id
    : null
  addrPickerVisible.value = true
}

async function handleUpdateAddress() {
  savingAddr.value = true
  try {
    await updateOrderAddress(current.value.id, pickedAddressId.value)
    ElMessage.success('收货地址已更新')
    addrPickerVisible.value = false
    detailVisible.value = false
    loadData()                          // 刷新后明细里显示新快照
  } finally { savingAddr.value = false }
}

onMounted(loadData)
</script>

<style scoped>
.order-card { border:1px solid #ebeef5; border-radius:8px; padding:12px; margin-bottom:12px; background:#fff; }
.order-head { display:flex; justify-content:space-between; align-items:center; }
.order-no { font-size:12px; color:#909399; }
.order-body { margin-top:8px; display:flex; justify-content:space-between; font-size:13px; }
.order-time { color:#909399; font-size:12px; }
.price { color:#f56c6c; }
.order-actions { margin-top:10px; text-align:right; display:flex; gap:8px; justify-content:flex-end; }
.addr-snapshot { margin-bottom:10px; padding:8px 12px; background:#f5f7fa; border-radius:6px; font-size:13px; }
.addr-snapshot .label { color:#909399; margin-right:8px; }
.addr-list { display:grid; grid-template-columns:repeat(auto-fill, minmax(240px, 1fr)); gap:8px; }
.addr-item { border:1px solid #ebeef5; border-radius:8px; padding:10px; cursor:pointer; }
.addr-item.selected { border-color:#f56c6c; background:#fef0f0; }
.addr-line { display:flex; align-items:center; gap:8px; }
.addr-line .receiver { font-weight:600; }
.addr-line .phone { color:#606266; font-size:13px; }
.addr-text { margin-top:4px; font-size:13px; color:#303133; }
</style>
