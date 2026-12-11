package baosys.manager.infra.security;
import baosys.common.security.token.JwtConstants;
import baosys.manager.infra.database.mapper.UserLoginMapper;
import java.time.Instant;
import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.FactorGrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.stereotype.Component;

/**
 * 已验签内部 JWT 到认证中心账户身份的适配。
 */
@Component
public class InternalLoginAuthenticator {
    private final UserLoginMapper logins;
    public InternalLoginAuthenticator(UserLoginMapper logins) { this.logins = logins; }
    /**
     * JWT 已由框架验签；仅内部共享登录可以转换为认证中心用户身份。
     */
    public UsernamePasswordAuthenticationToken authenticateInternalLogin(Jwt jwt) {
        long loginId;
        try {
            loginId = Long.parseLong(jwt.getSubject());
        } catch (NumberFormatException exception) {
            throw new InvalidBearerTokenException("Invalid internal login", exception);
        }
        var accounts = logins.findInternalAccountIds(loginId, jwt.getClaimAsString("client_id"),
            JwtConstants.BROWSER_CLIENT_ID, SharedLoginGrant.TYPE.getValue());
        if (accounts.size() != 1) throw new InvalidBearerTokenException("Invalid internal login");
        Instant issuedAt = jwt.getIssuedAt() != null ? jwt.getIssuedAt() : Instant.now();
        List<GrantedAuthority> authorities = List.of(
            new SimpleGrantedAuthority("ACCOUNT"),
            FactorGrantedAuthority.withAuthority(FactorGrantedAuthority.BEARER_AUTHORITY)
                .issuedAt(issuedAt)
                .build()
        );
        var principal = User.withUsername(Long.toString(accounts.get(0)))
            .password("").authorities(authorities).build();
        return UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities());
    }
}
