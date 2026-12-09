package com.mallpro.common;

import lombok.Data;

/**
 * 【第 1 步 · 统一返回结构】
 *
 * 任务：定义全项目统一的响应包装 R{code, msg, data}。
 * 前端 request.js 的响应拦截器就是按这个结构拆的：
 *   if (body.code === 200) return body.data
 * 提示：
 **/
//Lombok 的 @Data 生成 getter/setter；再加无参构造和两个静态工厂方法：
@Data
public class R<T> {
    private Integer code;
    private T data;
    private String msg;

    //code=200, msg="success"
    public static <T> R<T>ok(T data){
        R<T> r = new R<>();
        r.setCode(200);
        r.setMsg("success");
        r.setData(data);
        return r;
    }
    public static <T> R<T> fail(int code,String msg){
        R<T> r = new R<>();
        r.setCode(code);
        r.setMsg(msg);
        return r;
    }
}
