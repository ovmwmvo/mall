package com.mallpro.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;

/**
 * 【第 2 步 · JWT 工具】
 * 注意 JJWT 0.12 的 API 和老教程不一样：是 verifyWith(key()) + parseSignedClaims()，
 * 不是老版的 setSigningKey + parseClaimsJws。抄老博客会编译不过。
 */
@Component
public class JwtUtil {
    /** 自定义 claim：登录时仍在使用默认口令，业务入口要求先改密 */
    public static final String CLAIM_MUST_CHANGE = "mustChangePassword";

    //登录时签发 token，请求时解析 token 取出 userId/tenantId。
    //两个配置字段（从 application.yml 的 mall.jwt.* 读，这就是 @Value 的用法）：
    @Value("${mall.jwt.secret}")
    private String secret;
    @Value("${mall.jwt.expiration-ms}")
    private long expirationMs;
    /** 刷新令牌有效期（默认 7 天）；access 缩短到 30 分钟后靠它续期 */
    @Value("${mall.jwt.refresh-expiration-ms:604800000}")
    private long refreshExpirationMs;

    //把 secret 字符串转密钥（密钥至少 32 字符，yml 里已经配够了）
    private SecretKey key(){
        return Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }


    public String generate(Long userId, Long tenantId, String username,
                           java.util.List<String> permissions, java.util.List<String> roles){
        return generate(userId, tenantId, username, permissions, roles, false);
    }

    /** 【默认口令强制修改】带 mustChangePassword 标记的 access：入口闸门只允许改密/登出/whoami/续期。 */
    public String generate(Long userId, Long tenantId, String username,
                           java.util.List<String> permissions, java.util.List<String> roles,
                           boolean mustChangePassword){
        //造 Map claims 放三个值 userId/tenantId/username
        Map<String, Object> claims = new HashMap<>();
        claims.put("userId", userId);
        claims.put("tenantId", tenantId);
        claims.put("username", username);
        claims.put("permissions", permissions);
        claims.put("roles", roles);
        claims.put("typ", "access");                      // 访问令牌标记：过滤器拒绝把 refresh 当 access 用
        claims.put("iatMs", System.currentTimeMillis());   // 毫秒签发时间：用户级撤销按毫秒比较，避免同秒误伤新 token
        if (mustChangePassword) claims.put(CLAIM_MUST_CHANGE, true);
        return Jwts.builder()//返回 String token：
                // jti：每个 token 唯一编号，登出时按它写入 Redis 黑名单
                .claims(claims).id(java.util.UUID.randomUUID().toString())
                .subject(username).issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis()+expirationMs))
                .signWith(key(),SignatureAlgorithm.HS256).compact();
    }
    /** C 端业主专用：多带一个 userType claim，后台命令据此拒绝。 */
    public String generateMember(Long userId, Long tenantId, String username, String userType){
        return generateMember(userId, tenantId, username, userType, false);
    }

    /** 同上，业主端也支持默认口令强制改密标记。 */
    public String generateMember(Long userId, Long tenantId, String username, String userType,
                                 boolean mustChangePassword){
        Map<String, Object> claims = new HashMap<>();
        claims.put("userId", userId);
        claims.put("tenantId", tenantId);
        claims.put("username", username);
        claims.put("userType", userType);
        claims.put("permissions", java.util.List.of());   // C 端无任何后台权限
        claims.put("roles", java.util.List.of("member"));
        claims.put("typ", "access");                      // 访问令牌标记：过滤器拒绝把 refresh 当 access 用
        claims.put("iatMs", System.currentTimeMillis());
        if (mustChangePassword) claims.put(CLAIM_MUST_CHANGE, true);
        return Jwts.builder()
                // jti：每个 token 唯一编号，登出时按它写入 Redis 黑名单
                .claims(claims).id(java.util.UUID.randomUUID().toString())
                .subject(username).issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis()+expirationMs))
                .signWith(key(),SignatureAlgorithm.HS256).compact();
    }

    /**
     * 【双 token · 刷新令牌】有效期长（默认 7 天），但服务端有记录（Redis `jwt:refresh:{jti}`），
     * 且一次性使用：每次 auth.refresh / member.refresh 都换发新的一对，旧 refresh 立刻作废。
     * claims 只放身份，不放 permissions/roles——续期时重新查库，权限变更能立刻反映到新 access 上。
     * userType：后台为 null，业主为 "member"。
     */
    public String generateRefresh(Long userId, Long tenantId, String username, String userType){
        Map<String, Object> claims = new HashMap<>();
        claims.put("userId", userId);
        claims.put("tenantId", tenantId);
        claims.put("username", username);
        if (userType != null) claims.put("userType", userType);
        claims.put("typ", "refresh");
        claims.put("iatMs", System.currentTimeMillis());
        return Jwts.builder()
                .claims(claims).id(java.util.UUID.randomUUID().toString())
                .subject(username).issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + refreshExpirationMs))
                .signWith(key(), SignatureAlgorithm.HS256).compact();
    }

    public long getExpirationMs() { return expirationMs; }

    public long getRefreshExpirationMs() { return refreshExpirationMs; }

    public Claims parse(String token){
        return Jwts.parser().verifyWith(key()).build().parseSignedClaims(token).getPayload();
    }//返回 Claims：
}
