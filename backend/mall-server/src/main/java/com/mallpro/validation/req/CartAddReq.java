package com.mallpro.validation.req;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * 加入购物车参数 DTO。
 * 演示三类注解：@NotNull（必填）、@Min/@Max（范围）。
 * 以前 CartAddCmd 只校验"能不能转成 long"，quantity=-5 也能过——
 * 负数数量会让购物车累计出错，这里一并堵上。
 */
public class CartAddReq {

    @NotNull(message = "缺少参数：spuId")
    @Min(value = 1, message = "spuId 必须为正数")
    private Long spuId;

    @NotNull(message = "缺少参数：quantity")
    @Min(value = 1, message = "数量至少为 1")
    @Max(value = 999, message = "单次加购不能超过 999")
    private Long quantity;

    public Long getSpuId() { return spuId; }
    public void setSpuId(Long spuId) { this.spuId = spuId; }
    public Long getQuantity() { return quantity; }
    public void setQuantity(Long quantity) { this.quantity = quantity; }
}
