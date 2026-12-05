package com.mallpro.common;

import lombok.Data;

import java.util.List;

/**
 * 【第 9 期 · 分页契约】api 模块里的纯 POJO，不依赖任何框架。
 *
 * 前端 Element Plus 的 el-table + el-pagination 吃这个结构：
 *   { records, total, current, size }
 *
 * 【为什么这里没有 of(IPage)】
 * 原来 of() 的参数是 MyBatis-Plus 的 IPage，那是 ORM 框架类型。
 * 契约模块若依赖 MP，等于把"调用方"也绑死在 MP 上——api 应该只依赖 JDK + Lombok。
 * 所以把 IPage → PageResult 的适配挪到 server 侧的 PageResultUtil，
 * 这里只保留一个接受四个基本值的通用工厂。
 */
@Data
public class PageResult<T> {
    private List<T> records;
    private long total;
    private long current;
    private long size;

    public static <T> PageResult<T> of(List<T> records, long total, long current, long size) {
        PageResult<T> r = new PageResult<>();
        r.setRecords(records);
        r.setTotal(total);
        r.setCurrent(current);
        r.setSize(size);
        return r;
    }
}
