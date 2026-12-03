package com.mallpro.common;

/**
 * 【第 1 步 · 业务异常】
 *
 * 任务：定义一个携带 code 的业务异常，让 Cmd 层能抛出"401 未登录 / 403 无权限 /
 * 参数错误"这类带状态码的错误，由全局异常处理器转成 R.fail。
 *
 * 提示：
 *   1. 继承 RuntimeException（运行时异常，不用在方法签名上 throws）。
 *   2. 两个字段：int code、String message（message 父类已有，用 super(msg) 传）。
 *   3. 两个构造器：
 *        BizException(String msg)          -> code 默认 500
 *        BizException(int code, String msg)
 *   4. 提供 getCode()
 */
// TODO: 定义 BizException
public class BizException extends RuntimeException {

    // TODO: int code 字段
    private int code;
    // TODO: 两个构造器
    public BizException(String msg) {
        this(500,msg);
    }
    public BizException(int code,String msg) {
        super(msg);
        this.code=code;
    }
    // TODO: getCode()
    public int getCode() {
        return code;
    }
}
