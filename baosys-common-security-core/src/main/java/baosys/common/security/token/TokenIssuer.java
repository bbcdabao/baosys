package baosys.common.security.token;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;

/**
 * 两种登录流程共用的业务令牌签发器，不依赖授权服务器、数据库或 Web 会话。
 * 调用方负责认证、授权及有效期策略；本类统一声明、签名和刷新令牌随机生成。
 */
public final class TokenIssuer {

    private final JwtEncoder encoder;
    private final SecureRandom random = new SecureRandom();

    public TokenIssuer(JwtEncoder encoder) {
        this.encoder = Objects.requireNonNull(encoder);
    }

    /**
     * 已由业务层验证的访问令牌主体。
     * @param subject 登录记录 ID，用于会话管理
     * @param accountId 稳定账户 ID，用于业务归属与审计
     * @param clientId 授权客户端标识
     * @param permissions 当前有效权限
     */
    public record AccessTokenSubject(
        String subject,
        long accountId,
        String clientId,
        List<String> permissions
    ) {
        public AccessTokenSubject {
            Objects.requireNonNull(subject);
            Objects.requireNonNull(clientId);
            if (accountId <= 0) {
                throw new IllegalArgumentException("Account ID must be positive");
            }
            permissions = permissions == null
                ? List.of()
                : permissions.stream().filter(Objects::nonNull).distinct().sorted().toList();
        }
    }

    public Jwt issueAccessToken(
        String issuer,
        AccessTokenSubject subject,
        Instant issuedAt,
        Instant expiresAt
    ) {
        requireLifetime(issuedAt, expiresAt);
        var claims = JwtClaimsSet.builder()
            .issuer(issuer)
            .subject(subject.subject())
            .claim(JwtConstants.ACCOUNT_ID_CLAIM, Long.toString(subject.accountId()))
            // JDBC 授权元数据反序列化支持 ArrayList，不能持久化 List.of/toList 的内部类型。
            .audience(new ArrayList<>(List.of(JwtConstants.ACCESS_TOKEN_AUDIENCE)))
            .issuedAt(issuedAt)
            .expiresAt(expiresAt)
            .id(UUID.randomUUID().toString())
            .claim(JwtConstants.CLIENT_ID_CLAIM, subject.clientId())
            .claim(JwtConstants.PERMISSIONS_CLAIM, new ArrayList<>(subject.permissions()))
            .build();
        return encoder.encode(
            JwtEncoderParameters.from(
                JwsHeader.with(SignatureAlgorithm.RS256)
                    .type(JwtConstants.ACCESS_TOKEN_TYPE)
                    .build(),
                claims
            )
        );
    }

    public OAuth2RefreshToken issueRefreshToken(Instant issuedAt, Instant expiresAt) {
        requireLifetime(issuedAt, expiresAt);
        byte[] bytes = new byte[96];
        random.nextBytes(bytes);
        return new OAuth2RefreshToken(
            Base64.getUrlEncoder().withoutPadding().encodeToString(bytes),
            issuedAt,
            expiresAt
        );
    }

    private static void requireLifetime(Instant issuedAt, Instant expiresAt) {
        if (!Objects.requireNonNull(expiresAt).isAfter(Objects.requireNonNull(issuedAt))) {
            throw new IllegalArgumentException("Token expiry must be after issuance");
        }
    }
}
