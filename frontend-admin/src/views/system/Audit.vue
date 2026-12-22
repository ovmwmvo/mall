<template>
  <el-card>
    <template #header>
      <div style="display:flex;justify-content:space-between;align-items:center">
        <span>审计日志（平台 admin）</span>
        <el-button v-permission.disable="'system:audit:list'" @click="loadData">刷新</el-button>
      </div>
    </template>

    <el-form :inline="true" :model="query" class="filter-bar">
      <el-form-item label="命令">
        <el-input v-model="query.serviceCode" placeholder="如 goods:list" clearable style="width:150px" />
      </el-form-item>
      <el-form-item label="操作人">
        <el-input v-model="query.username" placeholder="用户名" clearable style="width:130px" />
      </el-form-item>
      <el-form-item label="结果">
        <el-select v-model="query.success" clearable placeholder="全部" style="width:90px">
          <el-option label="成功" :value="1" />
          <el-option label="失败" :value="0" />
        </el-select>
      </el-form-item>
      <el-form-item label="从">
        <el-date-picker v-model="query.startDate" type="date" value-format="YYYY-MM-DD"
                        placeholder="开始日期" style="width:140px" />
      </el-form-item>
      <el-form-item label="到">
        <el-date-picker v-model="query.endDate" type="date" value-format="YYYY-MM-DD"
                        placeholder="结束日期" style="width:140px" />
      </el-form-item>
      <el-form-item>
        <el-button type="primary" @click="loadData">查询</el-button>
        <el-button @click="resetQuery">重置</el-button>
      </el-form-item>
    </el-form>

    <el-alert v-if="tip" :title="tip" type="error" show-icon closable class="mb" @close="tip = ''" />

    <el-table :data="list" v-loading="loading" border stripe size="small">
      <el-table-column prop="id" label="ID" width="80" />
      <el-table-column prop="createdAt" label="时间" width="165" />
      <el-table-column prop="serviceCode" label="命令" width="150" />
      <el-table-column prop="username" label="操作人" width="120" />
      <el-table-column prop="tenantId" label="租户" width="70" />
      <el-table-column prop="success" label="结果" width="70">
        <template #default="{ row }">
          <el-tag :type="row.success === 1 ? 'success' : 'danger'" size="small">
            {{ row.success === 1 ? '成功' : '失败' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="costMs" label="耗时(ms)" width="90" />
      <el-table-column prop="params" label="参数（已脱敏）" min-width="220" show-overflow-tooltip />
      <el-table-column prop="ip" label="IP" width="120" />
    </el-table>

    <el-pagination style="margin-top:16px;justify-content:flex-end"
                   layout="total, sizes, prev, pager, next" :total="total"
                   v-model:current-page="query.pageNum" v-model:page-size="query.pageSize"
                   :page-sizes="[10, 20, 50]"
                   @size-change="loadData" @current-change="loadData" />
  </el-card>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { listAudit } from '../../api/audit.js'

const list = ref([])
const total = ref(0)
const loading = ref(false)
const tip = ref('')
const query = reactive({
  serviceCode: '', username: '', success: null,
  startDate: '', endDate: '', pageNum: 1, pageSize: 10
})

async function loadData() {
  loading.value = true
  try {
    const params = { pageNum: query.pageNum, pageSize: query.pageSize }
    for (const key of ['serviceCode', 'username', 'success', 'startDate', 'endDate']) {
      const v = query[key]
      if (v !== null && v !== '') params[key] = v
    }
    const data = await listAudit(params)
    list.value = data.records
    total.value = data.total
  } catch (e) {
    tip.value = e?.msg || '加载审计日志失败'
  } finally {
    loading.value = false
  }
}

function resetQuery() {
  query.serviceCode = ''
  query.username = ''
  query.success = null
  query.startDate = ''
  query.endDate = ''
  query.pageNum = 1
  loadData()
}

onMounted(loadData)
</script>

<style scoped>
.filter-bar { margin-bottom: 8px; }
.mb { margin-bottom: 12px; }
</style>
