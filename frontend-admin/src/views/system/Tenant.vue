<template>
  <el-card>
    <template #header>
      <div style="display:flex;justify-content:space-between;align-items:center">
        <span>租户管理（平台 admin）</span>
        <div>
          <el-input v-model="query.tenantName" placeholder="搜索租户名称" style="width:180px;margin-right:8px"
                    clearable @keyup.enter="loadData" />
          <el-select v-model="query.status" placeholder="全部状态" clearable style="width:110px;margin-right:8px">
            <el-option label="正常" :value="1" />
            <el-option label="停用" :value="0" />
          </el-select>
          <el-button type="primary" @click="loadData">查询</el-button>
          <el-button type="success" v-permission="'system:tenant:create'" @click="openAdd">新建租户</el-button>
        </div>
      </div>
    </template>

    <el-alert v-if="tip" :title="tip" type="info" show-icon closable class="mb" @close="tip = ''" />

    <el-table :data="list" v-loading="loading" border stripe>
      <el-table-column prop="id" label="ID" width="70" />
      <el-table-column prop="tenantName" label="租户名称" />
      <el-table-column prop="tenantCode" label="租户编码" />
      <el-table-column prop="status" label="状态" width="90">
        <template #default="{ row }">
          <el-tag :type="row.status === 1 ? 'success' : 'info'">
            {{ row.status === 1 ? '正常' : '停用' }}
          </el-tag>
        </template>
      </el-table-column>
      <!-- 三端体系配额（2026-12-09）：平台 tenant 0 不受这两项限制 -->
      <el-table-column label="账号配额" width="110">
        <template #default="{ row }">后台 {{ row.maxUsers ?? '不限' }}</template>
      </el-table-column>
      <el-table-column label="业主配额" width="110">
        <template #default="{ row }">业主 {{ row.maxMembers ?? '不限' }}</template>
      </el-table-column>
      <el-table-column prop="createdAt" label="创建时间" width="170" />
      <el-table-column label="操作" width="220">
        <template #default="{ row }">
          <el-button size="small" v-permission.disable="'system:tenant:update'" @click="openEdit(row)">改名</el-button>
          <el-button v-if="row.status === 1" size="small" type="warning" v-permission.disable="'system:tenant:disable'"
                     @click="handleStatus(row, 'disable')">停用</el-button>
          <el-button v-else size="small" type="success" v-permission.disable="'system:tenant:enable'"
                     @click="handleStatus(row, 'enable')">启用</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-pagination style="margin-top:16px;justify-content:flex-end"
                   layout="total, sizes, prev, pager, next" :total="total"
                   v-model:current-page="query.pageNum" v-model:page-size="query.pageSize"
                   :page-sizes="[5, 10, 20]"
                   @size-change="loadData" @current-change="loadData" />

    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="460px">
      <el-form :model="form" label-width="90px">
        <el-form-item label="租户名称">
          <el-input v-model="form.tenantName" placeholder="2~50 字符" />
        </el-form-item>
        <el-form-item label="租户编码">
          <el-input v-model="form.tenantCode" :disabled="!!form.id"
                    placeholder="小写字母开头，2~32 位字母/数字/短横线" />
        </el-form-item>
        <el-form-item label="后台账号上限">
          <el-input-number v-model="form.maxUsers" :min="1" :max="99999" controls-position="right" />
          <span class="hint">sys_user，超出后不能再建后台账号</span>
        </el-form-item>
        <el-form-item label="业主上限">
          <el-input-number v-model="form.maxMembers" :min="1" :max="99999" controls-position="right" />
          <span class="hint">member_user，超出后业主不能注册</span>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="handleSave">确定</el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup>
// 【平台 admin · 租户管理】
// 只有 tenant_id=0 且带 super_admin 角色能进；后端 @MiniCmd(permission)
// 和 requirePlatformAdmin() 双重把关，前端页面只是把动作翻译成 API 调用。
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  disableTenant, enableTenant, createTenant,
  listTenants, updateTenant
} from '../../api/tenant.js'

const list = ref([])
const total = ref(0)
const loading = ref(false)
const saving = ref(false)
const tip = ref('')
const query = reactive({ tenantName: '', status: null, pageNum: 1, pageSize: 10 })
const dialogVisible = ref(false)
const dialogTitle = ref('')
const form = reactive({
  id: null, tenantName: '', tenantCode: '',
  maxUsers: 50, maxMembers: 500        // 与后端 TenantCreateCmd 默认值一致
})

async function loadData() {
  loading.value = true
  try {
    const params = { pageNum: query.pageNum, pageSize: query.pageSize }
    if (query.tenantName) params.tenantName = query.tenantName
    if (query.status !== null && query.status !== '') params.status = query.status
    const data = await listTenants(params)
    list.value = data.records
    total.value = data.total
  } catch (e) {
    tip.value = e?.msg || '加载租户列表失败'
  } finally {
    loading.value = false
  }
}

function openAdd() {
  form.id = null
  form.tenantName = ''
  form.tenantCode = ''
  form.maxUsers = 50
  form.maxMembers = 500
  dialogTitle.value = '新建租户'
  dialogVisible.value = true
}

function openEdit(row) {
  form.id = row.id
  form.tenantName = row.tenantName
  form.tenantCode = row.tenantCode
  // 老租户迁移后是 9999，照实回显，不强制改成新默认值
  form.maxUsers = row.maxUsers ?? 9999
  form.maxMembers = row.maxMembers ?? 9999
  dialogTitle.value = '修改租户与配额'
  dialogVisible.value = true
}

async function handleSave() {
  saving.value = true
  try {
    if (form.id) {
      await updateTenant(form.id, form.tenantName, form.maxUsers, form.maxMembers)
      ElMessage.success('已保存（配额仅拦新增，不追溯清理已有账号）')
    } else {
      await createTenant({
        tenantName: form.tenantName, tenantCode: form.tenantCode,
        maxUsers: form.maxUsers, maxMembers: form.maxMembers
      })
      ElMessage.success('租户已创建')
    }
    dialogVisible.value = false
    await loadData()
  } catch (e) {
    tip.value = e?.msg || '保存失败'
  } finally {
    saving.value = false
  }
}

async function handleStatus(row, action) {
  try {
    if (action === 'disable') {
      await ElMessageBox.confirm(
        `停用「${row.tenantName}」后，该租户下所有后台账号与 C 端业主将立即无法登录，` +
        '已登录的旧令牌也会被拒绝。确定停用？',
        '停用租户', { type: 'warning', confirmButtonText: '确定停用', cancelButtonText: '取消' })
      await disableTenant(row.id)
    } else {
      await enableTenant(row.id)
    }
    ElMessage.success(action === 'disable' ? '已停用' : '已启用')
    await loadData()
  } catch (e) {
    tip.value = e?.msg || '操作失败'
  }
}

onMounted(loadData)
</script>

<style scoped>
.mb { margin-bottom: 12px; }
.hint { margin-left: 8px; color: #909399; font-size: 12px; }
</style>
