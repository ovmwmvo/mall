package com.mallpro.cmd;

import lombok.extern.slf4j.Slf4j;
import org.springframework.aop.support.AopUtils;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * 【第 2 步 · 命令注册表】
 *
 * 任务：启动时扫描所有带 @MiniCmd 的 Bean，按 serviceCode 建索引，供 AppController 查表。
 *
 * 提示：
 *   1. 加 @Slf4j（日志）+ @Component（交给 Spring 管理）。
 *   2. 两个 Map 字段：
 *        Map<String, Cmd> commands = new HashMap<>();       // serviceCode → 命令对象
 *        Map<String, MiniCmd> metas = new HashMap<>();       // serviceCode → 注解（拿 permission）
 *   3. 构造器注入 ApplicationContext，在构造器里：
 *        context.getBeansWithAnnotation(MiniCmd.class) 拿到所有带注解的 Bean（Map<String,Object>）
 *        遍历 values()：
 *          bean.getClass().getAnnotation(MiniCmd.class) 取注解
 *          commands.put(anno.serviceCode(), (Cmd) bean)
 *          metas.put(anno.serviceCode(), anno)
 *        最后 log.info 打印注册了多少个命令
 *   4. 两个查询方法：find(serviceCode) 返回 Cmd；meta(serviceCode) 返回 MiniCmd。
 *
 * 核心机制：Spring 启动时把所有 @Component Bean 造好，注册表从容器里挑出带 @MiniCmd 的，
 * 建成"字符串 → 对象"的查找表。这样前端传一个字符串，就能找到对应命令——这就是命令模式。
 */
// TODO: 定义 CmdRegistry
@Component
@Slf4j
public class CmdRegistry {
    Map<String,Cmd> commands=new HashMap<>();
    Map<String,MiniCmd> metas=new HashMap<>();

    public CmdRegistry(ApplicationContext context){
        Map<String,Object> beans = context.getBeansWithAnnotation(MiniCmd.class);
        for(Object bean:beans.values()){
            //MiniCmd anno = bean.getClass().getAnnotation(MiniCmd.class);
            MiniCmd anno = AopUtils.getTargetClass(bean).getAnnotation(MiniCmd.class);
            commands.put(anno.serviceCode(), (Cmd)bean);
            metas.put(anno.serviceCode(), anno);
        }
        log.info("【练习】已注册页面{}个：{}",commands.size(),commands.keySet());
    }
    public Cmd find(String serviceCode){
        return commands.get(serviceCode);
    }
    public MiniCmd meta(String serviceCode){
        return metas.get(serviceCode);
    }
}
