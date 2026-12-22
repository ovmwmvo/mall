<template>
  <el-card>
    <template #header>
      <div class="header">
        <span>秒杀配置 · 手机专享</span>
        <div>
          <el-button size="small" v-permission.disable="'seckill:config:list'" @click="loadActivity">刷新</el-button>
          <el-button size="small" type="info" v-permission.disable="'seckill:config:list'" :loading="warmLoading" @click="handleWarmUp">预热库存</el-button>
          <el-button size="small" type="warning" v-permission.disable="'seckill:config:list'" @click="handleReconcile">对账</el-button>
        </div>
      </div>
    </template>

    <el-alert v-if="lastError" :title="lastError" type="error" show-icon closable class="mb" @close="lastError = ''" />
    <el-alert v-if="lastResult" :title="lastResult" type="success" show-icon closable class="mb" @close="lastResult = ''" />

    <el-row :gutter="20">
      <el-col :span="14">
        <el-descriptions :column="2" border>
          <el-descriptions-item label="商品">手机（spuId {{ SPU_ID }}）</el-descriptions-item>
          <el-descriptions-item label="秒杀价">¥{{ priceText }}</el-descriptions-item>
          <el-descriptions-item label="总库存">{{ activity.totalStock ?? '-' }}</el-descriptions-item>
          <el-descriptions-item label="剩余库存">
            <span :class="remainingStock === 0 ? 'danger' : 'ok'">{{ remainingStock }}</span>
          </el-descriptions-item>
          <el-descriptions-item label="活动状态">{{ statusText }}</el-descriptions-item>
          <el-descriptions-item label="我的状态">{{ activity.joined ? '已参与' : '未参与' }}</el-descriptions-item>
        </el-descriptions>

        <div class="countdown">
          距活动结束：<b>{{ countdownText }}</b>
        </div>
        <div class="actions">
          <el-button type="danger" size="large" v-permission.disable="'seckill:config:list'" :loading="grabbing" :disabled="!canGrab" @click="handleGrab">
            {{ grabButtonText }}
          </el-button>
          <span class="hint">{{ hintText }}</span>
        </div>
      </el-col>

      <el-col :span="10">
        <el-card shadow="never">
          <template #header>这一页在演示什么</template>
          <p><code>seckill:do</code>：限流 → Lua 原子预减 → 发 Stream 消息，立即返回「排队中」。</p>
          <p>订单由消费端异步落库，稍后到订单页查看（状态：待支付）。</p>
          <p>重复抢由 Redis 幂等集合拦截；消息发失败会原子回补库存。</p>
          <p>点「对账」可核对 Redis 库存、已抢人数与数据库订单是否一致。</p>
        </el-card>
      </el-col>
    </el-row>
  </el-card>
</template>

<script setup>
// 【第6期 D5 · 秒杀页逻辑】
// 倒计时用 setInterval 每秒更新 now，所有展示值都是 computed 派生出来的：
// 数据一变，按钮文案和倒计时自动重算，不用手动改 DOM。
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { doSeckill, getActivity, reconcile, warmUp } from '../../api/seckill'

const SPU_ID = 1
const activity = ref({})
const now = ref(Date.now())
const grabbing = ref(false)
const warmLoading = ref(false)
const lastError = ref('')
const lastResult = ref('')
let timer = null

const remainingStock = computed(() => activity.value.remainingStock ?? 0)
const priceText = computed(() =>
  activity.value.seckillPrice == null ? '-' : Number(activity.value.seckillPrice).toFixed(2))
const startTimeMs = computed(() => parseTime(activity.value.startTime))
const endTimeMs = computed(() => parseTime(activity.value.endTime))

const statusText = computed(() => {
  if (!activity.value.status) return '无活动'
  if (now.value < startTimeMs.value) return '未开始'
  if (now.value > endTimeMs.value) return '已结束'
  return '进行中'
})

const countdownText = computed(() => {
  const end = endTimeMs.value
  if (!end) return '--'
  const diff = end - now.value
  if (diff <= 0) return '活动已结束'
  const days = Math.floor(diff / 86400000)
  const hours = Math.floor((diff % 86400000) / 3600000)
  const minutes = Math.floor((diff % 3600000) / 60000)
  const seconds = Math.floor((diff % 60000) / 1000)
  return (days ? days + '天 ' : '') + `${pad(hours)}:${pad(minutes)}:${pad(seconds)}`
})

const canGrab = computed(() =>
  statusText.value === '进行中' && remainingStock.value > 0 && !activity.value.joined && !grabbing.value)

const grabButtonText = computed(() => {
  if (activity.value.joined) return '您已参与过'
  if (remainingStock.value === 0) return '已抢完'
  if (statusText.value !== '进行中') return '活动未开始/已结束'
  return '立即抢购'
})

const hintText = computed(() => {
  if (activity.value.joined) return '每人限抢一次，刷新页面后仍然有效'
  if (remainingStock.value === 0) return '库存已扣完，可等补偿任务修复后再试'
  return '抢到后先返回订单号，订单稍后异步落库'
})

function pad(n) { return String(n).padStart(2, '0') }

function parseTime(value) {
  if (!value) return 0
  // Jackson 输出 yyyy-MM-dd HH:mm:ss；Safari 不认 '-' 分隔，统一换成 '/'
  const time = new Date(String(value).replace(/-/g, '/')).getTime()
  return Number.isNaN(time) ? 0 : time
}

async function loadActivity() {
  try {
    activity.value = await getActivity(SPU_ID)
  } catch (e) {
    lastError.value = e?.msg || '加载活动失败'
  }
}

async function handleWarmUp() {
  warmLoading.value = true
  try {
    const message = await warmUp(SPU_ID)
    ElMessage.success(message || '预热完成')
    await loadActivity()
  } catch (e) {
    lastError.value = e?.msg || '预热失败'
  } finally {
    warmLoading.value = false
  }
}

async function handleGrab() {
  grabbing.value = true
  lastError.value = ''
  lastResult.value = ''
  try {
    const data = await doSeckill(SPU_ID)
    lastResult.value = `抢购成功，订单号 ${data.orderNo}（${data.tip}）`
    ElMessage.success('抢购成功，订单处理中')
    await loadActivity()
  } catch (e) {
    // 响应拦截器已经弹过错误，这里留一份页内提示便于对照
    lastError.value = e?.msg || '抢购失败'
  } finally {
    grabbing.value = false
  }
}

async function handleReconcile() {
  try {
    const list = await reconcile(SPU_ID)
    const result = list?.[0]
    if (!result) {
      ElMessage.info('暂无活动数据')
      return
    }
    const missing = result.missingUserIds?.length || 0
    const extra = result.extraUserIds?.length || 0
    if (missing === 0 && extra === 0 && !result.stockGap && !result.overSold) {
      ElMessage.success('对账正常：库存与订单一致')
    } else {
      ElMessage.warning(`发现差异：少卖 ${missing} 单 / 多卖 ${extra} 单 / 库存差 ${result.stockGap}`)
    }
  } catch (e) {
    lastError.value = e?.msg || '对账失败'
  }
}

onMounted(() => {
  loadActivity()
  timer = setInterval(() => { now.value = Date.now() }, 1000)
})
onUnmounted(() => {
  if (timer) clearInterval(timer)
})
</script>

<style scoped>
.header { display: flex; justify-content: space-between; align-items: center; }
.mb { margin-bottom: 16px; }
.countdown { margin-top: 20px; font-size: 15px; color: #606266; }
.countdown b { color: #f56c6c; font-size: 20px; }
.actions { margin-top: 16px; display: flex; align-items: center; gap: 12px; }
.hint { color: #909399; font-size: 12px; }
.danger { color: #f56c6c; font-weight: 600; }
.ok { color: #67c23a; font-weight: 600; }
</style>
