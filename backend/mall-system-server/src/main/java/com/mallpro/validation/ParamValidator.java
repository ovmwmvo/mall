package com.mallpro.validation;

import com.mallpro.common.BizException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import org.springframework.beans.MutablePropertyValues;
import org.springframework.validation.DataBinder;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;

/**
 * 【参数校验桥接器 · P2】
 *
 * 项目走"命令模式"：全后端只有 /app/{serviceCode}，参数是 Map&lt;String,String&gt;，
 * 不是标准 @RequestBody POJO，所以 @Valid 那套用不上。本类把两者桥接起来：
 *
 *   Map 参数 --DataBinder 绑定--> 带注解的 Req DTO --Validator 校验--> 违规消息
 *
 * 用法（在命令的 validate() 里一行）：
 *   check(req, params, CartAddReq.class);   // 抛 BizException(400, 第一条违规文案)
 *
 * 为什么 DTO 放 server 模块、不放 api：
 *   api 模块刻意只依赖 JDK+Lombok（调用方零依赖的前提），
 *   而 jakarta.validation 注解是运行时依赖，放这里不破坏 api 的纯粹性。
 *
 * 为什么用 Spring 注入的 Validator 而不是 Validation.buildDefaultValidatorFactory()：
 *   前者是 starter 自动配置的 LocalValidatorFactoryBean，支持消息插值（{min}/{max}）
 *   和 Spring 的消息源；后者是裸 Hibernate Validator，配置分散。
 */
@Component
public class ParamValidator {

    private final Validator validator;

    public ParamValidator(Validator validator) {
        this.validator = validator;
    }

    /**
     * 绑定 + 校验，校验失败抛 BizException(400, 第一条消息)。
     * @param req    命令传进来的原始 Map 参数
     * @param type   Req DTO 的 Class
     * @return 绑定并校验通过的 DTO 实例（命令可选用它取值，也可继续从 Map 取）
     */
    public <T> T check(Map<String, String> req, Class<T> type) {
        T bean;
        try {
            bean = type.getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new BizException(500, "参数对象无法实例化：" + type.getSimpleName());
        }

        // 1) Map → DTO 绑定。ignoreUnknownFields=true：Map 里可能有多余的 key（如调试参数），
        //    不因为 DTO 没声明就报错，保持向后兼容。
        DataBinder binder = new DataBinder(bean);
        binder.setIgnoreUnknownFields(true);
        try {
            binder.bind(new MutablePropertyValues(req));
        } catch (Exception e) {
            throw new BizException(400, "参数格式不正确");
        }
        // 类型转换失败（如 pageSize=abc）不抛异常，而是记进 BindingResult——
        // 不检查这里的话会被静默绑成默认值 0/null，绕过后面的注解校验。
        if (binder.getBindingResult().hasErrors()) {
            // FieldError.getField() 才是真正的字段名；getObjectName() 只会返回 "target"。
            org.springframework.validation.ObjectError err =
                    binder.getBindingResult().getAllErrors().get(0);
            String field = (err instanceof org.springframework.validation.FieldError fe)
                    ? fe.getField() : err.getDefaultMessage();
            throw new BizException(400, "参数格式不正确：" + field);
        }

        // 2) 注解校验。取第一条违规消息——教学项目快速失败即可，不做全量汇总。
        Set<ConstraintViolation<T>> violations = validator.validate(bean);
        if (!violations.isEmpty()) {
            ConstraintViolation<T> first = violations.iterator().next();
            throw new BizException(400, first.getMessage());
        }
        return bean;
    }
}
