package com.mallpro.cmd.goods;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.search.GoodsIndexSyncPublisher;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【ES 搜索 · 手动全量重建索引】
 *
 * 发一条 REBUILD 事件，由 mall-job-server 从 MySQL 全量重灌 ES 索引。
 * 用于索引漂移、首次接入或运维演练；幂等，可重复执行。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.GOODS_SYNC_INDEX, permission = "goods:list")
public class GoodsSyncIndexCmd extends BaseCmd {

    private final GoodsIndexSyncPublisher publisher;

    public GoodsSyncIndexCmd(GoodsIndexSyncPublisher publisher) {
        this.publisher = publisher;
    }

    @Override
    public void validate(Map<String, String> params) {
        requireLogin();
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        var recordId = publisher.publishRebuild();
        return Map.of("accepted", recordId != null, "op", "REBUILD");
    }
}
