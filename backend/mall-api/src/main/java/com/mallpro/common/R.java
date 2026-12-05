package com.mallpro.common;

import lombok.Data;

/**
 * 【第 1 步 · 统一返回结构】
 *
 * 任务：定义全项目统一的响应包装 R{code, msg, data}。
 * 前端 request.js 的响应拦截器就是按这个结构拆的：
 *   if (body.code === 200) return body.data
 *
 * 提示：
 *   1. 三个字段：Integer code、String msg、T data（泛型，装任意业务数据）。
 *   2. Lombok 的 @Data 生成 getter/setter；再加无参构造和两个静态工厂方法：
 *        public static <T> R<T> ok(T data)          -> code=200, msg="success"
 *        public static <T> R<T> fail(int code, String msg)
 *   3. 泛型静态方法写法：public static <T> R<T> ok(T data) { ... }
 *
 * 参考写法（想不出来可对照，但建议先自己写）：
 *   private Integer code;
 *   private String msg;
 *   private T data;
 */
// TODO: 定义 R<T> 类
@Data
public class R<T> {

    // TODO: 三个字段 + @Data 注解
    private Integer code;
    private T data;
    private String msg;

    // TODO: ok(T data) 静态方法
    public static <T> R<T>ok(T data){
        R<T> r = new R<>();
        r.setCode(200);
        r.setMsg("success");
        r.setData(data);
        return r;
    }

    // TODO: fail(int code, String msg) 静态方法
    public static <T> R<T> fail(int code,String msg){
        R<T> r = new R<>();
        r.setCode(code);
        r.setMsg(msg);
        return r;
    }
}
