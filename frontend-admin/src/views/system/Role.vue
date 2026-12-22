<template>
  <!-- 【C2 · 角色管理】模板已写好，你填下面的 script setup -->
  <el-card>
    <template #header>
      <div style="display:flex;justify-content:space-between;align-items:center">
        <span>角色管理</span>
        <div>
          <el-input v-model="query.roleName" placeholder="搜索角色名" style="width:180px;margin-right:8px"
                    clearable @keyup.enter="loadData" />
          <el-button type="primary" @click="loadData">查询</el-button>
          <el-button type="success" v-permission="'system:role:list'" @click="openAdd">新增角色</el-button>
        </div>
      </div>
    </template>

    <el-table :data="list" v-loading="loading" border stripe>
      <el-table-column prop="id" label="ID" width="80" />
      <el-table-column prop="roleName" label="角色名称" />
      <el-table-column prop="roleKey" label="角色标识" />
      <el-table-column prop="sort" label="排序" width="70" />
      <el-table-column prop="status" label="状态" width="80">
        <template #default="{ row }">
          <el-tag :type="row.status === 1 ? 'success' : 'info'">
            {{ row.status === 1 ? '正常' : '停用' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="240">
        <template #default="{ row }">
          <el-button size="small" v-permission.disable="'system:role:list'" @click="openEdit(row)">编辑</el-button>
          <el-button size="small" type="primary" v-permission.disable="'system:role:list'" @click="openAssign(row)">分配权限</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-pagination style="margin-top:16px;justify-content:flex-end"
                   layout="total, sizes, prev, pager, next"
                   :total="total"
                   v-model:current-page="query.pageNum"
                   v-model:page-size="query.pageSize"
                   :page-sizes="[5, 10, 20]"
                   @size-change="loadData" @current-change="loadData" />

    <!-- 新增/编辑弹窗 -->
    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="440px">
      <el-form :model="form" label-width="80px">
        <el-form-item label="角色名称"><el-input v-model="form.roleName" /></el-form-item>
        <el-form-item label="角色标识">
          <el-input v-model="form.roleKey" :disabled="!!form.id" placeholder="如 normal_user" />
        </el-form-item>
        <el-form-item label="排序"><el-input-number v-model="form.sort" :min="0" /></el-form-item>
        <el-form-item label="状态">
          <el-switch v-model="form.status" :active-value="1" :inactive-value="0" />
        </el-form-item>
        <el-form-item label="备注"><el-input v-model="form.remark" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" @click="handleSave">确定</el-button>
      </template>
    </el-dialog>

    <!-- 分配权限弹窗：树形勾选菜单 -->
    <el-dialog v-model="assignVisible" :title="'分配权限 - ' + (currentRole?.roleName || '')" width="480px">
      <!--
        el-tree 关键属性：
          :data="menuTree"        -- 树形数据（有 children 字段）
          show-checkbox           -- 显示勾选框
          node-key="id"           -- 用 id 作为节点唯一标识
          :props="{label:'menuName', children:'children'}"  -- 告诉树哪个字段是显示名、哪个是子节点
          ref="treeRef"           -- 拿到组件实例，才能调 setCheckedKeys / getCheckedKeys
        default-expand-all 默认展开全部节点
      -->
      <el-tree ref="treeRef" :data="menuTree" show-checkbox node-key="id"
               :props="{ label: 'menuName', children: 'children' }"
               default-expand-all style="max-height:400px;overflow:auto" />
      <template #footer>
        <el-button @click="assignVisible = false">取消</el-button>
        <el-button type="primary" @click="handleAssign">确定分配</el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup>
import {onMounted, reactive, ref} from "vue";
import {listMenus, listRoles, queryRoleMenuIds, saveRole} from "../../api/system.js";
import {ElMessage} from "element-plus";

const list = ref([]),total=ref(0),loading=ref(false)
const query = reactive({roleName:'',pageNum:1,pageSize:10})
const dialogVisible = ref(false),dialogTitle = ref('')
const form = reactive({id:null,roleName:'',roleKey:'',sort:0,status:1,remark:''})

const assignVisible = ref(false)
const currentRole = ref(null)
const menuTree = ref([])
const treeRef = ref(null)

async function loadData(){
  loading.value = true
  try{
    const data = await listRoles(query)
    list.value = data.records
    total.value = data.total
  }finally{
    loading.value = false
  }
}
function resetForm(){
  Object.assign(form,{id:null,roleName:'',roleKey:'',sort:0,status:1,remark:''})
}
function openAdd(){resetForm(); dialogTitle.value = '新增权限'; dialogVisible.value = true}
function openEdit(row) {
  resetForm(); Object.assign(form,row); dialogVisible.value = true
}
async function handleSave(){
  await saveRole(form)
  dialogVisible.value = false
  loadData()
}
// 【C2 · 角色管理逻辑】★ 你填这部分
//
// import { ref, reactive, onMounted, nextTick } from 'vue'
// import { ElMessage } from 'element-plus'
// import { listRoles, saveRole, listMenus, queryRoleMenuIds, assignMenu } from '../../api/system'
//
// 状态（照 User.vue 的套路）：
//   const list = ref([]), total = ref(0), loading = ref(false)
//   const query = reactive({ roleName: '', pageNum: 1, pageSize: 10 })
//   const dialogVisible = ref(false), dialogTitle = ref('')
//   const form = reactive({ id:null, roleName:'', roleKey:'', sort:0, status:1, remark:'' })
//
//   // 分配权限弹窗专用：
//   const assignVisible = ref(false)
//   const currentRole = ref(null)          // 当前正在分配的角色
//   const menuTree = ref([])               // 树形菜单数据
//   const treeRef = ref(null)              // el-tree 组件实例
//
// ===== 和 User.vue 一样的部分（照抄改字段）=====
//   loadData()：调 listRoles(query) → list.value = data.records; total.value = data.total
//   resetForm()：Object.assign(form, { id:null, roleName:'', roleKey:'', sort:0, status:1, remark:'' })
//   openAdd() / openEdit(row) / handleSave()：同 User.vue
//

// ===== 新增：菜单树（平铺 → 树）=====
//   function buildTree(flat) {
//     const map = {}
//     flat.forEach(m => { map[m.id] = { ...m, children: [] } })   // 先把每个节点放进 map
//     const roots = []
//     flat.forEach(m => {
//       const node = map[m.id]
//       if (m.parentId === 0) roots.push(node)                    // parentId=0 是根节点
//       else if (map[m.parentId]) map[m.parentId].children.push(node)  // 挂到父节点的 children
//     })
//     return roots
//   }
//
function buildTree(flat){
  const map = {}
  flat.forEach(m => {map[m.id] = { ...m, children: []}})
  const roots = []
  flat.forEach(m => {
    const node = map[m.id]
    if (m.parentId === 0)roots.push(node)
    else if (map[m.parentId])map[m.parentId].children.push(node)
  })
  return roots
}


// ===== 新增：分配权限 =====
//   async function openAssign(row) {
//     currentRole.value = row
//     assignVisible.value = true
//     const menus = await listMenus()              // 平铺菜单列表
//     menuTree.value = buildTree(menus)            // 拼成树
//     const checked = await queryRoleMenuIds(row.id)  // 已勾选的菜单 id
//     await nextTick()                              // 等 DOM 渲染出 el-tree
//     treeRef.value.setCheckedKeys(checked || [])   // 回显勾选状态
//   }
//
async function openAssign(row){
  currentRole.value = row
  assignVisible.value = true
  const menus = await listMenus()
  menuTree.value = buildTree(menus)
  const checked = await queryRoleMenuIds(row.id)
  await nextTick()
  treeRef.value.setCheckedKeys(checked||[])
}
//   async function handleAssign() {
//     const ids = treeRef.value.getCheckedKeys()    // 拿到所有勾选节点的 id
//     await assignMenu(currentRole.value.id, ids.join(','))  // 拼逗号串
//     ElMessage.success('分配成功')
//     assignVisible.value = false
//   }
//
//   onMounted(loadData)
//
async function handleAssign(){
  const ids = treeRef.value.getCheckedKeys()
  await assignMenu(currentRole.value.id, ids.join(','))
  ElMessage.success('分配成功')
  assignVisible.value = false
}
onMounted(loadData)
// 关键概念：
//   - buildTree：把平铺的 [{id,parentId,...}] 拼成树，O(n) 两遍遍历；
//   - nextTick：Vue 更新 DOM 是异步的，改了 menuTree 后必须等 DOM 渲染完才能操作 treeRef；
//   - getCheckedKeys：默认只返回叶子节点（父子联动时），如果父节点也选中但未全选子节点，
//     父 id 不在结果里——这是 el-tree 的默认行为，后面可以研究 check-strictly。
//
// TODO: 写 script setup 部分
</script>

<style scoped>
.el-card { margin: 0; }
</style>
