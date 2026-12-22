<template>
  <!-- 【菜单管理】平台超管专用：菜单定义是全局资源（tenant_id=0），增删改走 system:menu:* -->
  <div class="menu-page">
    <el-card>
      <template #header>
        <div class="card-header">
          <span>菜单管理</span>
          <el-button type="primary" size="small" v-permission="'system:menu:list'" @click="openAdd()">新增菜单</el-button>
        </div>
      </template>

      <el-table :data="menus" v-loading="loading" row-key="id" border size="small">
        <el-table-column prop="id" label="ID" width="70" />
        <el-table-column label="菜单名称" min-width="180">
          <!-- 按 parentId 做层级缩进，一眼看出树结构 -->
          <template #default="{ row }">
            <span :style="{ paddingLeft: (depthOf(row) * 18) + 'px' }">
              {{ row.parentId === 0 ? '' : '├ ' }}{{ row.menuName }}
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="menuType" label="类型" width="80">
          <template #default="{ row }">
            <el-tag size="small" :type="typeTag(row.menuType)">{{ typeLabel(row.menuType) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="path" label="路径" min-width="140" />
        <el-table-column prop="permission" label="权限标识" min-width="150" />
        <el-table-column prop="sort" label="排序" width="70" />
        <el-table-column label="操作" width="160" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" size="small" v-permission.disable="'system:menu:list'" @click="openEdit(row)">编辑</el-button>
            <el-button link type="danger" size="small" v-permission.disable="'system:menu:list'" @click="handleDelete(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <!-- 新增/编辑弹窗 -->
    <el-dialog v-model="dialogVisible" :title="editingId ? '编辑菜单' : '新增菜单'" width="500px">
      <el-form :model="form" label-width="90px" size="small">
        <el-form-item label="菜单名称" required>
          <el-input v-model="form.menuName" placeholder="如：用户管理" />
        </el-form-item>
        <el-form-item label="菜单类型" required>
          <el-radio-group v-model="form.menuType">
            <el-radio-button value="M">目录</el-radio-button>
            <el-radio-button value="C">菜单</el-radio-button>
            <el-radio-button value="F">按钮</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="上级菜单">
          <el-select v-model="form.parentId" clearable placeholder="顶层菜单" style="width:100%">
            <el-option label="（顶层）" :value="0" />
            <el-option v-for="m in parentOptions" :key="m.id" :label="m.menuName" :value="m.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="路由路径" v-if="form.menuType !== 'F'">
          <el-input v-model="form.path" placeholder="/system/user" />
        </el-form-item>
        <el-form-item label="组件路径" v-if="form.menuType === 'C'">
          <el-input v-model="form.component" placeholder="system/User" />
        </el-form-item>
        <el-form-item label="权限标识">
          <el-input v-model="form.permission" placeholder="system:user:list（可留空）" />
        </el-form-item>
        <el-form-item label="图标">
          <el-input v-model="form.icon" placeholder="可选，如 User" />
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="form.sort" :min="0" :max="999" />
        </el-form-item>
        <el-form-item label="状态">
          <el-switch v-model="form.statusOn" active-text="启用" inactive-text="停用" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="handleSave">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { listMenus, saveMenu, deleteMenu } from '../../api/system'

const menus = ref([])
const loading = ref(false)
const saving = ref(false)
const dialogVisible = ref(false)
const editingId = ref(null)
const form = ref(emptyForm())

function emptyForm() {
  return { menuName: '', menuType: 'C', parentId: 0, path: '', component: '',
           permission: '', icon: '', sort: 0, statusOn: true }
}

// 父菜单候选：只能选目录(M)或菜单(C)当父，按钮(F)是叶子；编辑时排除自己和自己的子树
const parentOptions = computed(() => menus.value.filter(m =>
  m.menuType !== 'F' && m.id !== editingId.value && m.parentId !== editingId.value))

function typeLabel(t) { return { M: '目录', C: '菜单', F: '按钮' }[t] || t }
function typeTag(t) { return { M: 'warning', C: 'primary', F: 'info' }[t] || '' }

// 算层级深度用于缩进：沿 parentId 往上找，最多防 20 层死循环
function depthOf(row) {
  let d = 0, cur = row
  while (cur && cur.parentId && d < 20) {
    cur = menus.value.find(m => m.id === cur.parentId)
    d++
  }
  return d
}

async function load() {
  loading.value = true
  try { menus.value = await listMenus() }
  finally { loading.value = false }
}

function openAdd() { editingId.value = null; form.value = emptyForm(); dialogVisible.value = true }

function openEdit(row) {
  editingId.value = row.id
  form.value = {
    menuName: row.menuName, menuType: row.menuType, parentId: row.parentId ?? 0,
    path: row.path || '', component: row.component || '', permission: row.permission || '',
    icon: row.icon || '', sort: row.sort ?? 0, statusOn: row.status === 1
  }
  dialogVisible.value = true
}

async function handleSave() {
  saving.value = true
  try {
    await saveMenu({
      ...(editingId.value ? { id: editingId.value } : {}),
      menuName: form.value.menuName,
      menuType: form.value.menuType,
      parentId: form.value.parentId,
      path: form.value.path,
      component: form.value.component,
      permission: form.value.permission,
      icon: form.value.icon,
      sort: form.value.sort,
      status: form.value.statusOn ? 1 : 0
    })
    ElMessage.success(editingId.value ? '修改成功' : '新增成功')
    dialogVisible.value = false
    await load()
  } finally { saving.value = false }
}

async function handleDelete(row) {
  try {
    await ElMessageBox.confirm(`确认删除菜单「${row.menuName}」？有下级菜单时需先删下级。`,
      '提示', { type: 'warning' })
    await deleteMenu(row.id)
    ElMessage.success('删除成功')
    await load()
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') console.error(e)
  }
}

onMounted(load)
</script>

<style scoped>
.card-header { display: flex; justify-content: space-between; align-items: center; }
</style>
