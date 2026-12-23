package com.mallpro.cmd.goods;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.BizException;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.GoodsSpu;
import com.mallpro.mapper.GoodsSpuMapper;
import com.mallpro.search.GoodsIndexSyncPublisher;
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
        GoodsSpu spu = (id == null) ? new GoodsSpu() : goodsMapper.selectById(id);
        if (id != null && spu == null) {
            throw new BizException(404, "商品不存在");
        }

        if (params.containsKey("name")) spu.setName(params.get("name"));
        if (params.containsKey("subtitle")) spu.setSubtitle(params.get("subtitle"));
        if (params.containsKey("mainImage")) spu.setMainImage(params.get("mainImage"));
        if (params.containsKey("price")) spu.setPrice(new BigDecimal(params.get("price")));
        if (params.containsKey("stock")) spu.setStock(Integer.valueOf(params.get("stock")));
        if (params.containsKey("status")) spu.setStatus(Integer.valueOf(params.get("status")));
        if (params.containsKey("categoryId")) spu.setCategoryId(Long.valueOf(params.get("categoryId")));
        if (params.containsKey("tenantId")) spu.setTenantId(Long.valueOf(params.get("tenantId")));
        if (spu.getStatus() == null) spu.setStatus(1);
        if (spu.getStock() == null) spu.setStock(0);
        if (spu.getPrice() == null) spu.setPrice(BigDecimal.ZERO);
        if (spu.getTenantId() == null) spu.setTenantId(1L);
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
