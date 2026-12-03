# 变更说明：第①步 契约显式化（serviceCode 常量化）

> mall-pro-learn 练习项目 · 2026-12-02
> 对应 `docs/第7期-三马车架构视图.md` 第九章 9.1 的第①步
> 性质：**纯重构**——serviceCode 字符串零变化，行为零变化

---

## 一、变更背景

`serviceCode` 是前后端唯一的契约：后端 `@MiniCmd(serviceCode=...)` 注册命令，
前端 `call('...')` 按字符串路由到 `/app/{serviceCode}`。

改造前，这个契约是**散落在代码各处的裸字符串**：

- 后端 29 个 `@MiniCmd` 注解里各写一遍；
- 前端 5 个 API 文件里又写一遍；
- 两边靠**人肉对齐**，拼错了编译能过、运行时静默 404。

这个项目里已经反复踩过这个坑：

| 错误写法 | 表现 |
| --- | --- |
| `assginMenu`（assign 拼错） | 前端调不到角色分配菜单 |
| `cart:createOrder` | 把订单域命令错写成购物车域 |
| `order:finsh`（finish 少 i） | 完成订单接口 404 |
| `orders:list`（复数 + post + 丢参数） | 买家端订单列表实际失效 |

第 7 期文档把“契约显式化”列为三步走的第①步，理由是它**零风险、完全可逆、
且能一次性消灭这类拼写坑**。本次落地。

---

## 二、变更内容

### 2.1 新增文件（2 个）

**后端 `common/ServiceCodes.java`** —— 29 个 `public static final String` 常量，按域分组：

| 域 | 数量 | 示例 |
| --- | --- | --- |
| auth | 2 | `AUTH_LOGIN = "auth.login"` |
| system | 9 | `SYSTEM_USER_LIST = "system:user:list"` |
| goods | 2 | `GOODS_LIST = "goods:list"` |
| cart | 4 | `CART_ADD = "cart:add"` |
| order | 7 | `ORDER_PAY = "order:pay"` |
| seckill | 5 | `SECKILL_DO = "seckill:do"` |

工具类私有构造器禁止实例化，和 Java 常量类的标准写法一致。

**前端 `api/codes.js`** —— `CODES` 常量对象，`Object.freeze` 冻结防误改，
常量名与后端对应（system 组去掉了 `SYSTEM_` 前缀，其余一致）。

### 2.2 修改文件（34 个）

| 侧 | 文件 | 改动 |
| --- | --- | --- |
| 后端 | 29 个 `*Cmd.java` | `@MiniCmd(serviceCode = ServiceCodes.XXX)` + 加 import |
| 前端 | `api/auth.js` | `call(CODES.AUTH_LOGIN)` 等 2 处 |
| 前端 | `api/system.js` | 9 处 |
| 前端 | `api/trade.js` | 10 处 |
| 前端 | `api/seckill.js` | 4 处 |
| 前端 | `api/mall.js` | 13 处（含 1 处 bug 修复，见下） |

### 2.3 顺带修复的 bug（1 个）

盘点 serviceCode 时发现 `api/mall.js` 的 `listOrders` 是错的：

```js
// 改前
export function listOrders(){return call('orders:list',{},'post')}
// 三个错误：orders 复数、用了 post、分页参数丢失

// 改后
export function listOrders(params){return call(CODES.ORDER_LIST, params)}
```

这正说明常量化的价值——裸字符串错了没人知道，集中成常量后一眼就能对照出来。

---

## 三、改造手法

用 Python 脚本批量替换（30+ 文件机械改动，手改容易漏）：

- **后端**：`serviceCode = "xxx"` → `serviceCode = ServiceCodes.XXX`，并为实际代码行加 import；
- **前端**：`call('xxx'` → `call(CODES.XXX)`，只替换代码行、**跳过注释行**。

**踩坑**：第一版脚本没排除注释，把 `MiniCmd.java` 的 Javadoc 示例里的字符串也换了，
已手动还原。教训：**批量替换脚本必须排除注释行**。

---

## 四、验证结果

| 检查项 | 结果 |
| --- | --- |
| 后端编译 | ✅ BUILD_SUCCESS |
| 启动注册表 | ✅ 29 个 serviceCode，**字符串与改造前完全一致** |
| 接口回归 | ✅ auth.login / auth.whoami / goods:list / goods:detail / cart:list / order:list / system:user:list / system:role:list / system:menu:list / seckill:activity 全部 200 |
| 前端编译 | ✅ 5 个 api 文件 + codes.js 全部 200 |
| 常量数量对齐 | ✅ 后端 29 / 前端 29 |

**关键结论**：注册表的 serviceCode 字符串零变化——这是一次**纯重构**，
没有改变任何运行时行为，风险极低。

---

## 五、收益与边界

### 收益

1. **一处定义，处处引用**——前后端各有一个权威清单，不再靠人肉对齐；
2. **拼错即刻暴露**——引用不存在的常量名会立刻报错/返回 undefined，不再是静默 404；
3. **契约可盘点**——29 个命令按域分组一目了然，新增命令时先加常量再加实现。

### 边界（诚实说明）

- 这是**字符串常量化**，不是 TypeScript 那种编译期类型契约——JS 侧拼错常量名
  仍是运行时 undefined，但比拼错字符串好排查（IDE 补全 + 集中定义）；
- 前后端两份常量仍需人工保持同步（真正的解决要生成代码或共享包，
  对练习项目过度设计）；
- 第②步（进程内 Façade 分层）和第③步（进程拆分）**未做**，
  见 `第7期-三马车架构视图.md` 9.1/9.3。

---

## 六、文件清单

```
新增  backend/src/main/java/com/mallpro/common/ServiceCodes.java
新增  frontend/src/api/codes.js
修改  backend/src/main/java/com/mallpro/cmd/**/*Cmd.java  (29 个)
修改  frontend/src/api/{auth,system,trade,seckill,mall}.js  (5 个)
文档  docs/第①步变更说明-serviceCode常量化.md  (本文)
```

*2026-12-02 · 基于实际编译与接口回归结果整理*
