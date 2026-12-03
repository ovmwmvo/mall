package com.mallpro.common;

import lombok.Data;

import java.util.List;

/**
 * 【C1 · 分页返回结构】
 *
 * 任务：定义前端表格需要的分页信封 { records, total, current, size }。
 *
 * 提示：
 *   1. @Data
 *   2. 四个字段：
 *        List<T> records;   // 当前页数据
 *        long total;        // 总记录数
 *        long current;      // 当前页码
 *        long size;         // 每页条数
 *   3. 静态工厂方法：
 *        public static <T> PageResult<T> of(com.baomidou.mybatisplus.core.metadata.IPage<T> page) {
 *          PageResult<T> r = new PageResult<>();
 *          r.setRecords(page.getRecords());
 *          r.setTotal(page.getTotal());
 *          r.setCurrent(page.getCurrent());
 *          r.setSize(page.getSize());
 *          return r;
 *        }
 *      （IPage 是 MyBatis-Plus 的分页结果对象，of() 把框架的类型转成我们自己的信封）
 *
 * 前端 Element Plus 的 el-table + el-pagination 正好吃这个结构。
 */
// TODO: 定义 PageResult<T>
@Data
public class PageResult<T> {
    private List<T> records;
    private long total;
    private long current;
    private long size;

    public static <T> PageResult<T> of(com.baomidou.mybatisplus.core.metadata.IPage<T> page) {
        PageResult<T> r = new PageResult<>();
        r.setRecords(page.getRecords());
        r.setTotal(page.getTotal());
        r.setCurrent(page.getCurrent());
        r.setSize(page.getSize());
        return r;
    }

}
