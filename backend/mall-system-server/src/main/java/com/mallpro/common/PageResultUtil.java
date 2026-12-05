package com.mallpro.common;

import com.baomidou.mybatisplus.core.metadata.IPage;

/**
 * 【第 9 期 · 框架适配层】把 MyBatis-Plus 的 IPage 转成 api 模块的纯契约 PageResult。
 *
 * 这层的存在意义就是"脏活隔离"：api 模块只见 JDK 类型，ORM 的依赖留在 server。
 * 换成 MyBatis 原生 / JPA / 别的分页框架时，只改这一个文件，契约不动。
 */
public final class PageResultUtil {

    private PageResultUtil() {}

    public static <T> PageResult<T> of(IPage<T> page) {
        return PageResult.of(page.getRecords(), page.getTotal(), page.getCurrent(), page.getSize());
    }
}
