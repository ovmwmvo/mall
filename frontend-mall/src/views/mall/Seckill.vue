<template>
  <!-- 【第8期 · 买家秒杀页】模板已写好，你填 script setup -->
  <el-card>
    <template #header><span>限时秒杀</span></template>
    <el-row :gutter="16">
      <el-col :xs="24" :sm="10">
        <div class="seckill-img">手机</div>
      </el-col>
      <el-col :xs="24" :sm="14">
        <div class="seckill-title">手机 · 秒杀专享</div>
        <div class="seckill-price">¥{{ priceText }}</div>
        <div class="seckill-stock">库存 {{ remaining }} / {{ activity.totalStock || '-' }}</div>
        <div class="seckill-count">距结束：<b>{{ countdown }}</b></div>
        <el-button type="danger" size="large" style="margin-top:12px;width:100%"
                   :loading="grabbing" :disabled="!canGrab" @click="handleGrab">
          {{ buttonText }}
        </el-button>
        <div v-if="lastResult" class="result">{{ lastResult }}</div>
      </el-col>
    </el-row>
  </el-card>
</template>

<script setup>
// 【秒杀页逻辑】★ 你填（可参照 seckill/Config.vue，但这是买家版——没有预热/对账按钮）
//
// import { ref, computed, onMounted, onUnmounted } from 'vue'
// import { ElMessage } from 'element-plus'
// import { getActivity, doSeckill } from '../../api/mall'
//
// const SPU_ID = 1
// const activity = ref({}), now = ref(Date.now()), grabbing = ref(false)
// const lastResult = ref('')
// let timer = null
//
// const priceText = computed(() => activity.value.seckillPrice == null ? '-' : Number(activity.value.seckillPrice).toFixed(2))
// const remaining = computed(() => activity.value.remainingStock ?? 0)
// const countdown = computed(() => { ... 照 Config.vue 的 countdownText 抄 ... })
// const canGrab = computed(() => remaining.value > 0 && !activity.value.joined && !grabbing.value)
// const buttonText = computed(() => {
//   if (activity.value.joined) return '您已参与过'
//   if (remaining.value === 0) return '已抢完'
//   return '立即秒杀'
// })
//
// async function loadActivity() { activity.value = await getActivity(SPU_ID) }
// async function handleGrab() {
//   grabbing.value = true
//   try {
//     const data = await doSeckill(SPU_ID)
//     lastResult.value = `抢购成功！订单号 ${data.orderNo}，订单处理中`
//     ElMessage.success('抢购成功')
//     await loadActivity()
//   } finally { grabbing.value = false }
// }
//
// onMounted(() => { loadActivity(); timer = setInterval(() => { now.value = Date.now() }, 1000) })
// onUnmounted(() => { if (timer) clearInterval(timer) })
//
// 提示：countdown 的完整实现在 views/seckill/Config.vue 第 84-94 行，直接复制过来改。
//
// TODO: 写 script setup
import { ref, computed, onMounted, onUnmounted } from 'vue'
import { ElMessage } from 'element-plus'
import { getActivity, doSeckill } from '../../api/mall'

const SPU_ID = 1
const activity = ref({}), now = ref(Date.now()), grabbing = ref(false)
const lastResult = ref('')
let timer = null

const priceText = computed(() => activity.value.seckillPrice == null ? '-' : Number(activity.value.seckillPrice).toFixed(2))
const remaining = computed(() => activity.value.remainingStock ?? 0)
const endTimeMs = computed(() => {
  const t = new Date(String(activity.value.endTime || '').replace(/-/g,'/')).getTime()
  return Number.isNaN(t) ? 0 : t
})
function pad(n){ return String(n).padStart(2,'0') }

const countdown = computed(() => {const end = endTimeMs.value
  if (!end) return '--'
  const diff = end - now.value
  if (diff <= 0) return '活动已结束'
  const days = Math.floor(diff / 86400000)
  const hours = Math.floor((diff % 86400000) / 3600000)
  const minutes = Math.floor((diff % 3600000) / 60000)
  const seconds = Math.floor((diff % 60000) / 1000)
  return (days ? days + '天 ' : '') + `${pad(hours)}:${pad(minutes)}:${pad(seconds)}`})
const canGrab = computed(() => remaining.value > 0 && !activity.value.joined && !grabbing.value)
const buttonText = computed(() => {
  if (activity.value.joined) return '您已参与过'
  if (remaining.value === 0) return '已抢完'
  return '立即秒杀'
})

async function loadActivity() { activity.value = await getActivity(SPU_ID) }
async function handleGrab() {
  grabbing.value = true
  try {
    const data = await doSeckill(SPU_ID)
    lastResult.value = `抢购成功！订单号 ${data.orderNo}，订单处理中`
    ElMessage.success('抢购成功')
    await loadActivity()
  } finally { grabbing.value = false }
}

onMounted(() => { loadActivity(); timer = setInterval(() => { now.value = Date.now() }, 1000) })
onUnmounted(() => { if (timer) clearInterval(timer) })

</script>

<style scoped>
.seckill-img { height:240px; display:flex; align-items:center; justify-content:center; background:#f5f7fa; color:#c0c4cc; font-size:48px; border-radius:8px; }
.seckill-title { font-size:18px; font-weight:600; }
.seckill-price { color:#f56c6c; font-size:32px; font-weight:600; margin:8px 0; }
.seckill-stock { color:#606266; font-size:13px; }
.seckill-count { margin-top:8px; color:#909399; font-size:13px; }
.seckill-count b { color:#f56c6c; font-size:16px; }
.result { margin-top:10px; padding:8px; background:#f0f9eb; color:#67c23a; font-size:12px; border-radius:4px; }
@media (max-width:768px) { .seckill-img { height:160px; } }
</style>
