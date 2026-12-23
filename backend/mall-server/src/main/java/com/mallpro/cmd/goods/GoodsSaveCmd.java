package com.mallpro.cmd.goods;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.BizException;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.GoodsSpu;
import com.mallpro.mapper.GoodsSpuMapper;
import com.mallpro.search.GoodsIndexSyncPublisher;
import com.mallpro.tenant.TenantContext;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Map;

/**
 * 【ES 搜索 · 商品写入闭环】
 *
 * 项目原本只有种子商品、没有商品写命令，导致 ES 索引同步链路没有真实触发点。
 * 本命令提供最小的新增/更新能力，用于验证「MySQL 写入 → Stream 事件 → ES 索引 → 搜索命中」：
 *   - 写 MySQL 仍是真相源，事务提交后再发事件；
 *   - 事件带完整快照，由 mall-job-server 异步同步 ES；
 *   - 权限码复用 goods:list，不动 RBAC 权限表。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.GOODS_SAVE, permission = "goods:list")
public class GoodsSaveCmd extends BaseCmd {

    private final GoodsSpuMapper goodsMapper;
    private final GoodsIndexSyncPublisher publisher;

    public GoodsSaveCmd(GoodsSpuMapper goodsMapper, GoodsIndexSyncPublisher publisher) {
        this.goodsMapper = goodsMapper;
        this.publisher = publisher;
    }

    @Override
    public void validate(Map<String, String> params) {
        requireLogin();
        // 【A01】商品写入是后台行为，业主 token 不得进入（与 MEMBER_ALLOWED 形成双保险）
        if (isMember()) throw new BizException(403, "请使用后台账号操作");
        require(params, "name");
        if (params.get("name").isBlank()) {
            throw new BizException(400, "商品名称不能为空");
        }
        if (params.containsKey("price")) {
            try {
                if (new BigDecimal(params.get("price")).compareTo(BigDecimal.ZERO) < 0) {
                    throw new BizException(400, "价格不能为负数");
                }
            } catch (NumberFormatException e) {
                throw new BizException(400, "价格格式不正确");
            }
        }
        if (params.containsKey("stock")) {
            try {
                if (Integer.parseInt(params.get("stock")) < 0) {
                    throw new BizException(400, "库存不能为负数");
                }
            } catch (NumberFormatException e) {
                throw new BizException(400, "库存格式不正确");
            }
        }
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        Long id = params.containsKey("id") && !params.get("id").isBlank()
                ? Long.valueOf(params.get("id")) : null;
        GoodsSpu spu;
        if (id == null) {
            spu = new GoodsSpu();
        } else {
            spu = goodsMapper.selectById(id);
            if (spu == null) throw new BizException(404, "商品不存在");
            // 【A01 归属覆盖】不能按 id 改别租户商品
            requireSameTenant(spu.getTenantId(), "商品不存在");
        }

        if (params.containsKey("name")) spu.setName(params.get("name"));
        if (params.containsKey("subtitle")) spu.setSubtitle(params.get("subtitle"));
        if (params.containsKey("mainImage")) spu.setMainImage(params.get("mainImage"));
        if (params.containsKey("price")) spu.setPrice(new BigDecimal(params.get("price")));
        if (params.containsKey("stock")) spu.setStock(Integer.valueOf(params.get("stock")));
        if (params.containsKey("status")) spu.setStatus(Integer.valueOf(params.get("status")));
        if (params.containsKey("categoryId")) spu.setCategoryId(Long.valueOf(params.get("categoryId")));
        // 【A01】tenantId 从服务端上下文定，绝不接受前端传参跨租户写商品：
        // 平台 tenant 0 可显式指定目标租户（默认 1），普通租户强制写入自己的 tenantId。
        if (TenantContext.isPlatform()) {
            spu.setTenantId(params.containsKey("tenantId") && !params.get("tenantId").isBlank()
                    ? Long.valueOf(params.get("tenantId")) : 1L);
        } else {
            spu.setTenantId(TenantContext.get());
        }
        if (spu.getStatus() == null) spu.setStatus(1);
        if (spu.getStock() == null) spu.setStock(0);
        if (spu.getPrice() == null) spu.setPrice(BigDecimal.ZERO);
        if (spu.getDeleted() == null) spu.setDeleted(0);

        if (id == null) {
            goodsMapper.insert(spu);
        } else {
            goodsMapper.updateById(spu);
        }
        // 事务已落库，再发异步同步事件
        publisher.publishUpsert(spu);
        return spu;
    }
}
