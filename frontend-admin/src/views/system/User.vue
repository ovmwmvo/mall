<template>
  <!-- 【C1 · 用户管理】模板已写好，你填下面的 script setup -->
  <el-card>
    <template #header>
      <div style="display:flex;justify-content:space-between;align-items:center">
        <span>用户管理</span>
        <div>
          <el-input v-model="query.username" placeholder="搜索用户名" style="width:180px;margin-right:8px"
                    clearable @keyup.enter="loadData" />
          <el-button type="primary" @click="loadData">查询</el-button>
          <el-button type="success" v-permission="'system:user:list'" @click="openAdd">新增用户</el-button>
        </div>
      </div>
    </template>

    <!-- 表格：data 绑定列表，v-loading 绑定加载状态 -->
    <el-table :data="list" v-loading="loading" border stripe>
      <el-table-column prop="id" label="ID" width="80" />
      <el-table-column prop="username" label="用户名" />
      <el-table-column prop="nickname" label="昵称" />
      <el-table-column prop="phone" label="手机" />
      <el-table-column prop="email" label="邮箱" />
      <el-table-column prop="status" label="状态" width="80">
        <template #default="{ row }">
          <el-tag :type="row.status === 1 ? 'success' : 'info'">
            {{ row.status === 1 ? '正常' : '停用' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="220">
        <template #default="{ row }">
          <el-button size="small" v-permission.disable="'system:user:list'" @click="openEdit(row)">编辑</el-button>
          <el-button size="small" type="warning" v-permission.disable="'system:user:list'" @click="handleResetPwd(row)">重置密码</el-button>
          <el-button size="small" type="danger" v-permission.disable="'system:user:list'" @click="handleDelete(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <!-- 分页：total 总数，v-model:current-page / v-model:page-size 双向绑定页码和每页条数 -->
    <el-pagination style="margin-top:16px;justify-content:flex-end"
                   layout="total, sizes, prev, pager, next"
                   :total="total"
                   v-model:current-page="query.pageNum"
                   v-model:page-size="query.pageSize"
                   :page-sizes="[5, 10, 20]"
                   @size-change="loadData" @current-change="loadData" />

    <!-- 新增/编辑弹窗 -->
    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="480px">
      <el-form :model="form" label-width="70px">
        <el-form-item label="用户名">
          <el-input v-model="form.username" :disabled="!!form.id" />
        </el-form-item>
        <el-form-item label="密码" v-if="!form.id">
          <el-input v-model="form.password" type="password" placeholder="新增时必填" />
        </el-form-item>
        <el-form-item label="昵称"><el-input v-model="form.nickname" /></el-form-item>
        <el-form-item label="手机"><el-input v-model="form.phone" /></el-form-item>
        <el-form-item label="邮箱"><el-input v-model="form.email" /></el-form-item>
        <el-form-item label="状态">
          <el-switch v-model="form.status" :active-value="1" :inactive-value="0" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" @click="handleSave">确定</el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup>
import {onMounted, reactive, ref} from "vue";
import {deleteUser, listUsers, resetPwd, saveUser} from "../../api/system.js";
import {ElMessage, ElMessageBox} from "element-plus";

const list = ref([])
const total = ref(0)
const loading = ref(false)
const query = reactive({username:'', pageNum:1, pageSize:10})
const dialogVisible = ref(false)
const dialogTitle = ref('')
const form = reactive({id:null, username:'',password:'', nickname:'', phone:'', email:'', status:1})

async function loadData() {
  loading.value = true
  try{
    const data = await listUsers(query)
    list.value = data.records
    total.value = data.total
  }finally{
    loading.value = false
  }
}


// 【C1 · 用户管理逻辑】★ 你填这部分
//
// import { ref, reactive, onMounted } from 'vue'
// import { ElMessage, ElMessageBox } from 'element-plus'
// import { listUsers, saveUser, deleteUser, resetPwd } from '../../api/system'
//
// 状态：
//   const list = ref([])                 // 表格数据
//   const total = ref(0)                 // 总条数
//   const loading = ref(false)           // 表格转圈
//   const query = reactive({ username: '', pageNum: 1, pageSize: 10 })
//   const dialogVisible = ref(false)
//   const dialogTitle = ref('')
//   const form = reactive({ id: null, username: '', password: '', nickname: '', phone: '', email: '', status: 1 })
//
// 方法：
//   async function loadData() {
//     loading.value = true
//     try {
//       const data = await listUsers(query)   // data 就是后端的 PageResult{records,total,...}
//       list.value = data.records
//       total.value = data.total
//     } finally { loading.value = false }
//   }
//
//   function resetForm() { Object.assign(form, { id:null, username:'', password:'', nickname:'', phone:'', email:'', status:1 }) }
//   function openAdd() { resetForm(); dialogTitle.value = '新增用户'; dialogVisible.value = true }
//   function openEdit(row) { resetForm(); Object.assign(form, row); dialogTitle.value = '编辑用户'; dialogVisible.value = true }
function resetForm(){Object.assign(form, { id:null, username:'',password:'', nickname:'', phone:'', email:'', status:1 })}
function openAdd(){resetForm(); dialogTitle.value = '新增用户'; dialogVisible.value = true}

function openEdit(row){resetForm(); Object.assign(form,row); form.password=''; dialogTitle.value='编辑用户'; dialogVisible.value=true}

//   async function handleSave() {
//     await saveUser(form)                 // 有 id 走编辑，没 id 走新增（后端判断）
//     ElMessage.success('保存成功')
//     dialogVisible.value = false
//     loadData()                           // 刷新列表
//   }
async function handleSave(){
  await saveUser(form)
  ElMessage.success('保存成功')
  dialogVisible.value = false
  loadData()
}
//
//   async function handleDelete(row) {
//     await ElMessageBox.confirm(`确定删除用户 ${row.username}?`, '提示', { type:'warning' })
//     await deleteUser(row.id)
//     ElMessage.success('删除成功')
//     loadData()
//   }
//
async function handleDelete(row){
  await ElMessageBox.confirm(`确定删除用户 ${row.username}?`,'提示',{type:"warning"})
  await deleteUser(row.id)
  ElMessage.success('删除成功')
  loadData()
}
//   async function handleResetPwd(row) {
//     await ElMessageBox.confirm(`确定重置 ${row.username} 的密码为 123456?`, '提示')
//     await resetPwd(row.id)
//     ElMessage.success('已重置')
//   }
//
//   onMounted(loadData)                    // 页面挂载就加载列表
//
async function handleResetPwd(row){
  const {value} = await ElMessageBox.prompt(
      `请输入 ${row.username} 的新密码`,'修改密码',
      {inputType:'password',inputPattern:/\S{6,}/, inputErrorMessage:'密码至少6位'})
  await resetPwd(row.id,value)
  ElMessage.success('密码修改成功')
}
// 注意：api 返回的 data 已经是 request.js 拆过信封的 R.data，直接用 .records/.total。
//
onMounted(loadData)
// TODO: 写 script setup 部分
</script>

<style scoped>
.el-card { margin: 0; }
</style>
