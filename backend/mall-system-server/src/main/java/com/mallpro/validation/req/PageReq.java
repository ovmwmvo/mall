package com.mallpro.validation.req;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/**
 * 通用分页参数 DTO：所有列表命令共用。
 * 重点是把 pageSize 的上限从"无"变成 100——以前传 999999999 会直接喂给
 * MyBatis-Plus 的分页插件申请超大内存，是真实的可用性缺口。
 *
 * 注意：这里给的是宽松上界，仅防滥用；不追求业务最优值。
 */
public class PageReq {

    @Min(value = 1, message = "页码至少为 1")
    private long pageNum = 1;

    @Min(value = 1, message = "每页条数至少为 1")
    @Max(value = 100, message = "每页条数不能超过 100")
    private long pageSize = 10;

    public long getPageNum() { return pageNum; }
    public void setPageNum(long pageNum) { this.pageNum = pageNum; }
    public long getPageSize() { return pageSize; }
    public void setPageSize(long pageSize) { this.pageSize = pageSize; }
}
