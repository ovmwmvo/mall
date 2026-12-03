package com.mallpro.cmd;

import java.util.Map;

/**
 * 【第 2 步 · 命令接口】
 *
 * 任务：定义所有命令都要实现的接口——两段式：先校验，再执行。
 *
 * 提示：
 *   1. 声明两个方法：
 *        void validate(Map<String, String> params);   // 只校验参数，不碰业务
 *        Object doCmd(Map<String, String> params);    // 执行业务，返回数据（放进 R.data）
 *   2. 为什么返回 Object 而不是具体类型？因为不同命令返回的数据不一样
 *      （登录返回 token，商品列表返回 List），用 Object 通用；泛型在上一层 R<T> 里解决。
 *
 * 这个接口是"统一入口"能把任意命令一视同仁的基础——AppController 只认 Cmd 接口，
 * 不关心具体是登录还是下单。
 */
// TODO: 定义 Cmd 接口及两个方法
public interface Cmd {
    public void validate(Map<String,String> params);
    Object doCmd(Map<String,String> params);
}
