<template>
  <!-- 【第5期 · 订单列表页】模板已写好，你填 script setup -->
  <el-card>
    <template #header>
      <div style="display:flex;align-items:center;justify-content:space-between">
        <span>订单列表</span>
        <!-- 两种视角：我的订单按 user_id，本店订单按 tenant_id（含业主单） -->
        <el-radio-group v-model="scope" size="small" @change="handleScopeChange">
          <el-radio-button value="mine">我的订单</el-radio-button>
          <el-radio-button value="merchant">本店订单</el-radio-button>
        </el-radio-group>
      </div>
    </template>

    <el-table :data="orders" v-loading="loading" border stripe>
      <el-table-column prop="orderNo" label="订单号" width="200" />
      <!-- 本店订单视角多显示买家与身份，方便商家分辨业主单 -->
      <el-table-column v-if="scope === 'merchant'" label="买家" width="150">
        <template #default="{ row }">
          {{ row.receiver || '-' }}
          <el-tag v-if="row.userType === 'member'" size="small" type="success" style="margin-left:4px">业主</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="totalAmount" label="金额" width="120">
        <template #default="{ row }">¥{{ row.totalAmount }}</template>
      </el-table-column>
      <el-table-column prop="state" label="状态" width="100">
        <template #default="{ row }">
          <el-tag :type="stateTag(row.state)">{{ stateText(row.state) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="createdAt" label="下单时间" />
      <!-- 状态机按钮：不同状态显示不同操作，非法操作在 UI 层就不出现 -->
      <el-table-column label="操作" width="280">
        <template #default="{ row }">
          <el-button v-if="row.state === '1000'" size="small" type="primary" v-permission.disable="'order:list'" @click="handlePay(row)">支付</el-button>
          <el-button v-if="row.state === '1000'" size="small" type="danger" v-permission.disable="'order:list'" @click="handleCancel(row)">取消</el-button>
          <el-button v-if="row.state === '2000'" size="small" v-permission.disable="'order:list'" @click="handleDeliver(row)">发货</el-button>
          <el-button v-if="row.state === '3000'" size="small" v-permission.disable="'order:list'" @click="handleFinish(row)">完成</el-button>
          <el-button size="small" v-permission.disable="'order:list'" @click="showItems(row)">明细</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-pagination style="margin-top:16px;justify-content:flex-end"
                   layout="total, prev, pager, next" :total="total"
                   v-model:current-page="query.pageNum" v-model:page-size="query.pageSize"
                   @current-change="loadData" />

    <!-- 订单明细弹窗 -->
    <el-dialog v-model="detailVisible" title="订单明细" width="560px">
      <el-descriptions :column="1" border v-if="currentOrder">
        <el-descriptions-item label="订单号">{{ currentOrder.orderNo }}</el-descriptions-item>
        <el-descriptions-item label="金额">¥{{ currentOrder.totalAmount }}</el-descriptions-item>
        <el-descriptions-item label="状态">{{ stateText(currentOrder.state) }}</el-descriptions-item>
        <!-- 收货信息快照：买家下单时落库，发货就照这个寄 -->
        <el-descriptions-item v-if="currentOrder.receiver" label="收货信息">
          {{ currentOrder.receiver }}（{{ currentOrder.phone }}）{{ currentOrder.addressDetail }}
        </el-descriptions-item>
      </el-descriptions>
      <div style="margin-top:16px;font-weight:500">商品清单：</div>
      <el-table :data="orderItems" v-loading="detailLoading" border size="small" style="margin-top:8px">
        <el-table-column prop="spuName" label="商品" />
        <el-table-column prop="price" label="单价" width="90">
          <template #default="{ row }">¥{{ row.price }}</template>
        </el-table-column>
        <el-table-column prop="quantity" label="数量" width="70" />
        <el-table-column label="小计" width="100">
          <template #default="{ row }">¥{{ (row.price * row.quantity).toFixed(2) }}</template>
        </el-table-column>
      </el-table>
    </el-dialog>
  </el-card>
</template>

<script setup>
// 【第5期 · 订单页逻辑】★ 你填这部分（比商品页简单）
//
// import { ref, reactive, onMounted } from 'vue'
// import { listOrders } from '../../api/trade'
//
// 状态：
//   const orders = ref([]), total = ref(0), loading = ref(false)
//   const query = reactive({ pageNum: 1, pageSize: 10 })
//   const detailVisible = ref(false), currentOrder = ref(null)
//
// 方法：
//   async function loadData() {
//     loading.value = true
//     try {
//       const data = await listOrders(query)
//       orders.value = data.records
//       total.value = data.total
//     } finally { loading.value = false }
//   }
//
//   // 状态机映射：1000待支付 2000已支付 3000已发货 4000已完成 5000已取消
//   const STATE_MAP = {
//     '1000': { text: '待支付', tag: 'warning' },
//     '2000': { text: '已支付', tag: 'success' },
//     '3000': { text: '已发货', tag: 'primary' },
//     '4000': { text: '已完成', tag: 'info' },
//     '5000': { text: '已取消', tag: 'danger' }
//   }
//   function stateText(s) { return (STATE_MAP[s] || {}).text || '未知' }
//   function stateTag(s)  { return (STATE_MAP[s] || {}).tag || 'info' }
//
//   function showItems(row) { currentOrder.value = row; detailVisible.value = true }
//
//   onMounted(loadData)
//
// 关键概念：
//   - 状态映射表 STATE_MAP：把后端的数字字符串状态码翻译成中文 + Element Plus 标签颜色；
//     这种"码 ↔ 文案"映射前端很常见，比写一串 if-else 清晰；
//   - (STATE_MAP[s] || {}) 防空：未知状态不会报错，显示"未知"。
//
// TODO: 写 script setup 部分
import {onMounted, reactive, ref} from "vue";
import {deliverOrder, finishOrder, listOrder, listMerchantOrder, payOrder, cancelOrder,orderDetail} from "../../api/trade.js";
import {ElMessage} from "element-plus";

const orders = ref([]),total = ref(0),loading = ref(false);
const query = reactive({pageNum: 1, pageSize: 10});
const scope = ref('mine');   // mine=我的订单（按 user_id）/ merchant=本店订单（按 tenant_id）
const detailVisible = ref(false),currentOrder = ref(null);
// 【订单明细 · 新状态】你加：
//   const orderItems = ref([]), detailLoading = ref(false)
// import 里加 orderDetail（改第 99 行那行，别新写一行！）
const orderItems = ref([])
const detailLoading = ref(false)
async function loadData() {
  loading.value = true;
  try{
    // 两种视角调两条命令：后端各自用自己的隔离维度，前端不重复造过滤逻辑。
    const data = scope.value === 'merchant'
        ? await listMerchantOrder(query)
        : await listOrder(query)
    orders.value = data.records
    total.value = data.total
  }finally {
    loading.value = false;
  }
}
function handleScopeChange() {
  query.pageNum = 1
  loadData()
}

const STATE_MAP = {
  '1000':{text:'待支付',tag:'warning'},
  '2000':{text:'已支付',tag:'success'},
  '3000':{text:'已发货',tag:'primary'},
  '4000':{text:'已完成',tag:'info'},
  '5000':{text:'已取消',tag:'danger'},
}
function stateText(s) {return(STATE_MAP[s]||{}).text||'未知'}
function stateTag(s){return(STATE_MAP[s]||{}).tag||'info'}
// 【订单明细 · 改 showItems 为异步】原来只有一行存 row，现在要查明细：
//   async function showItems(row) {
//     currentOrder.value = row
//     detailVisible.value = true
//     detailLoading.value = true
//     try { orderItems.value = await orderDetail(row.id) } finally { detailLoading.value = false }
//   }
async function showItems(row){
  currentOrder.value = row;
  detailVisible.value = true
  detailLoading.value = true
  try {
    orderItems.value = await orderDetail(row.id)
  }finally {
    detailLoading.value = false;
  }
}
onMounted(loadData)

// 【支付状态机 · 按钮处理】★ 你补这部分
//
// import 里加上：payOrder, deliverOrder, finishOrder, cancelOrder（从 api/trade）
// ElMessage 也要 import（现在还没导）。
//
// 四个函数同一个套路（改函数名/提示语）：
//   async function handlePay(row) {
//     await payOrder(row.id)
//     ElMessage.success('支付成功')
//     loadData()                      -- 刷新列表看状态变化
//   }
//   handleCancel / handleDeliver / handleFinish 照抄，改函数名和提示语。
//
// TODO: 写这四个按钮处理函数


async function handlePay(row){
  await payOrder(row.id)
  ElMessage.success('支付成功')
  loadData()
}
async function handleCancel(row){
  await cancelOrder(row.id)
  ElMessage.success('订单已取消')
  loadData()
}
async function handleDeliver(row){
  await deliverOrder(row.id)
  ElMessage.success('发货成功')
  loadData()
}
async function handleFinish(row){
  await finishOrder(row.id)
  ElMessage.success('订单已完成')
  loadData()
}



</script>

<style scoped>
.el-card { margin: 0; }
</style>
