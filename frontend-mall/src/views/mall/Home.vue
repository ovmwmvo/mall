<template>
  <!-- 【第8期 · 买家首页】模板已写好，你填 script setup -->
  <div>
    <el-carousel v-if="banners.length" height="160px" :autoplay="false">
      <el-carousel-item v-for="b in banners" :key="b.id">
        <div class="banner" :style="{ background: b.color }">{{ b.text }}</div>
      </el-carousel-item>
    </el-carousel>

    <div class="section-title">商品列表</div>
    <!-- 商品卡片网格：手机 2 列、PC 4 列，CSS 响应式 -->
    <div class="goods-grid">
      <div v-for="g in goods" :key="g.id" class="goods-card" @click="router.push('/mall/detail/' + g.id)">
        <div class="goods-img">{{ g.name?.charAt(0) }}</div>
        <div class="goods-name">{{ g.name }}</div>
        <div class="goods-sub">{{ g.subtitle }}</div>
        <div class="goods-bottom">
          <span class="price">¥{{ g.price }}</span>
          <el-button size="small" type="danger" @click.stop="quickAdd(g)">加购</el-button>
        </div>
      </div>
    </div>
    <el-empty v-if="!goods.length" description="暂无商品" />
    <el-pagination style="margin-top:16px;justify-content:center"
                   layout="prev, pager, next" :total="total" :page-size="12"
                   v-model:current-page="pageNum" @current-change="loadData" />
  </div>
</template>

<script setup>
// 【买家首页逻辑】★ 你填
//
// import { ref, onMounted } from 'vue'
// import { useRouter } from 'vue-router'
// import { ElMessage } from 'element-plus'
// import { listGoods, addToCart } from '../../api/mall'
//
// const router = useRouter()
// const goods = ref([]), total = ref(0), pageNum = ref(1)
// const banners = ref([{ id: 1, text: '限时秒杀 · 手机 199 元', color: '#f56c6c' }])
//
// async function loadData() {
//   const data = await listGoods({ pageNum: pageNum.value, pageSize: 12 })
//   goods.value = data.records
//   total.value = data.total
// }
//
// async function quickAdd(g) {
//   await addToCart(g.id, 1)
//   ElMessage.success(`已加入 ${g.name}`)
// }
//
// onMounted(loadData)
//
// 关键：@click.stop 阻止事件冒泡——点"加购"按钮时不会触发卡片的跳转。
//
// TODO: 写 script setup
import {useRouter} from "vue-router";
import {onMounted, ref} from "vue";
import {addToCart, listGoods} from "../../api/mall.js";
import {ElMessage} from "element-plus";

const router = useRouter();
const goods = ref([]), total = ref(0), pageNum = ref(1);
const banners = ref([{id:1, text: '限时秒杀 · 手机 199 元', color: '#f56c6c' }]);

async function loadData() {
  const data = await listGoods({pageNum: pageNum.value, pageSize: 12});
  goods.value = data.records;
  total.value = data.total;
}
async function quickAdd(g) {
  await addToCart(g.id,1)
  ElMessage.success(`已加入${g.name}`)
}
onMounted(loadData)
</script>

<style scoped>
.banner { height: 160px; display:flex; align-items:center; justify-content:center; color:#fff; font-size:22px; border-radius:8px; }
.section-title { font-size:16px; font-weight:600; margin:20px 0 12px; }
.goods-grid { display:grid; grid-template-columns:repeat(4,1fr); gap:12px; }
.goods-card { background:#fff; border-radius:8px; padding:12px; cursor:pointer; box-shadow:0 1px 4px rgba(0,0,0,.06); }
.goods-img { height:100px; display:flex; align-items:center; justify-content:center; background:#f5f7fa; color:#c0c4cc; font-size:40px; border-radius:6px; }
.goods-name { margin-top:8px; font-size:14px; font-weight:500; }
.goods-sub { font-size:12px; color:#909399; height:16px; overflow:hidden; white-space:nowrap; text-overflow:ellipsis; }
.goods-bottom { margin-top:8px; display:flex; justify-content:space-between; align-items:center; }
.price { color:#f56c6c; font-size:16px; font-weight:600; }
@media (max-width:768px) { .goods-grid { grid-template-columns:repeat(2,1fr); gap:8px; } .banner { height:120px; } }
</style>
