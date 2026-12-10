<template>
  <el-card>
    <template #header>
      <div class="card-head">
        <span>收货地址</span>
        <el-button type="danger" size="small" @click="openAdd">新增地址</el-button>
      </div>
    </template>

    <el-empty v-if="!addresses.length" description="还没有收货地址" />

    <div v-for="a in addresses" :key="a.id" class="addr-card">
      <div class="addr-line1">
        <span class="receiver">{{ a.receiver }}</span>
        <span class="phone">{{ a.phone }}</span>
        <el-tag v-if="a.isDefault === 1" type="danger" size="small">默认</el-tag>
      </div>
      <div class="addr-text">{{ a.province }} {{ a.city }} {{ a.district }} {{ a.detail }}</div>
      <div class="addr-actions">
        <el-button v-if="a.isDefault !== 1" size="small" text @click="handleSetDefault(a)">设为默认</el-button>
        <el-button size="small" text @click="openEdit(a)">编辑</el-button>
        <el-button size="small" text type="danger" @click="handleDelete(a)">删除</el-button>
      </div>
    </div>

    <!-- 新增/编辑弹窗 -->
    <el-dialog v-model="dialogVisible" :title="form.id ? '编辑地址' : '新增地址'" width="90%">
      <el-form :model="form" label-width="80px" size="large">
        <el-form-item label="收货人">
          <el-input v-model="form.receiver" maxlength="20" placeholder="收货人姓名" />
        </el-form-item>
        <el-form-item label="手机号">
          <el-input v-model="form.phone" maxlength="11" placeholder="11 位手机号" />
        </el-form-item>
        <el-form-item label="省">
          <el-input v-model="form.province" placeholder="省" />
        </el-form-item>
        <el-form-item label="市">
          <el-input v-model="form.city" placeholder="市" />
        </el-form-item>
        <el-form-item label="区/县">
          <el-input v-model="form.district" placeholder="区/县" />
        </el-form-item>
        <el-form-item label="详细地址">
          <el-input v-model="form.detail" maxlength="100" placeholder="街道、门牌号" />
        </el-form-item>
        <el-form-item label="设为默认">
          <el-switch v-model="form.isDefault" :active-value="1" :inactive-value="0" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="danger" :loading="submitting" @click="handleSubmit">保存</el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  listAddress, addAddress, updateAddress, deleteAddress, setDefaultAddress
} from '../../api/address'

const addresses = ref([])
const dialogVisible = ref(false)
const submitting = ref(false)

const emptyForm = () => ({
  id: null, receiver: '', phone: '',
  province: '', city: '', district: '', detail: '', isDefault: 0
})
const form = ref(emptyForm())

async function loadData() {
  addresses.value = await listAddress()
}

function openAdd() {
  form.value = emptyForm()
  dialogVisible.value = true
}

function openEdit(a) {
  form.value = { ...a }        // 拷贝一份，取消编辑不影响列表
  dialogVisible.value = true
}

async function handleSubmit() {
  submitting.value = true
  try {
    if (form.value.id) {
      await updateAddress(form.value)
      ElMessage.success('已保存')
    } else {
      await addAddress(form.value)
      ElMessage.success('已新增')
    }
    dialogVisible.value = false
    loadData()
  } finally {
    submitting.value = false
  }
}

async function handleSetDefault(a) {
  await setDefaultAddress(a.id)
  ElMessage.success('已设为默认')
  loadData()
}

async function handleDelete(a) {
  await ElMessageBox.confirm(
    `确定删除「${a.receiver}」这条地址吗？`, '提示', { type: 'warning' })
  await deleteAddress(a.id)
  ElMessage.success('已删除')
  loadData()
}

onMounted(loadData)
</script>

<style scoped>
.card-head { display: flex; justify-content: space-between; align-items: center; }
.addr-card { border:1px solid #ebeef5; border-radius:8px; padding:12px; margin-bottom:12px; background:#fff; }
.addr-line1 { display:flex; align-items:center; gap:10px; }
.receiver { font-weight:600; font-size:15px; }
.phone { color:#606266; font-size:13px; }
.addr-text { margin-top:6px; font-size:13px; color:#303133; }
.addr-actions { margin-top:8px; text-align:right; }
</style>
