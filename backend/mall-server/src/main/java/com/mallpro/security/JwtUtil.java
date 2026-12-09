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
 *
 * 任务：登录时签发 token，请求时解析 token 取出 userId/tenantId。
 *
 * 提示：
 *   1. @Component 交给 Spring 管理。
 *   2.
 *        @Value("${mall.jwt.secret}") private String secret;
 *        @Value("${mall.jwt.expiration-ms}") private long expirationMs;
 *   3. 私有方法 key()：把 secret 字符串转密钥
 *        return Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
 *      （密钥至少 32 字符，yml 里已经配够了）
 *   4. generate(Long userId, Long tenantId, String username) 返回 String token：
 *        造 Map claims 放三个值 userId/tenantId/username
 *        Jwts.builder().claims(claims).subject(username).issuedAt(new Date())
 *            .expiration(new Date(System.currentTimeMillis() + expirationMs))
 *            .signWith(key(), SignatureAlgorithm.HS256).compact();
 *   5. parse(String token) 返回 Claims：
 *        return Jwts.parser().verifyWith(key()).build().parseSignedClaims(token).getPayload();
 *
 * 注意 JJWT 0.12 的 API 和老教程不一样：是 verifyWith(key()) + parseSignedClaims()，
 * 不是老版的 setSigningKey + parseClaimsJws。抄老博客会编译不过。
 */
// TODO: 定义 JwtUtil
@Component
public class JwtUtil {
    //两个配置字段（从 application.yml 的 mall.jwt.* 读，这就是 @Value 的用法）：
    @Value("${mall.jwt.secret}")
    private String secret;

    @Value("${mall.jwt.expiration-ms}")
    private long expirationMs;

    private SecretKey key(){
        return Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }

    public String generate(Long userId, Long tenantId, String username,
                           java.util.List<String> permissions, java.util.List<String> roles){
        Map<String, Object> claims = new HashMap<>();
        claims.put("userId", userId);
        claims.put("tenantId", tenantId);
        claims.put("username", username);
        claims.put("permissions", permissions);
        claims.put("roles", roles);
        return Jwts.builder()
                .claims(claims).subject(username).issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis()+expirationMs))
                .signWith(key(),SignatureAlgorithm.HS256).compact();
    }
    /** C 端业主专用：多带一个 userType claim，后台命令据此拒绝。 */
    public String generateMember(Long userId, Long tenantId, String username, String userType){
        Map<String, Object> claims = new HashMap<>();
        claims.put("userId", userId);
        claims.put("tenantId", tenantId);
        claims.put("username", username);
        claims.put("userType", userType);
        claims.put("permissions", java.util.List.of());   // C 端无任何后台权限
        claims.put("roles", java.util.List.of("member"));
        return Jwts.builder()
                .claims(claims).subject(username).issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis()+expirationMs))
                .signWith(key(),SignatureAlgorithm.HS256).compact();
    }

    public Claims parse(String token){
        return Jwts.parser().verifyWith(key()).build().parseSignedClaims(token).getPayload();
    }
}
