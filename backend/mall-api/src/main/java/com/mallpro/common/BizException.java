package com.mallpro.common;

/**
 * 【第 1 步 · 业务异常】
 * 任务：定义一个携带 code 的业务异常，让 Cmd 层能抛出"401 未登录 / 403 无权限 /
 * 参数错误"这类带状态码的错误，由全局异常处理器转成 R.fail。
 */

//继承 RuntimeException（运行时异常，不用在方法签名上 throws）
public class BizException extends RuntimeException {
    private int code;
    //code 默认 500
    public BizException(String msg) {
        this(500,msg);
    }
    //两个字段：int code、String message（message 父类已有，用 super(msg) 传）。
    public BizException(int code,String msg) {
        super(msg);
        this.code=code;
    }
    public int getCode() {
        return code;
    }
}
