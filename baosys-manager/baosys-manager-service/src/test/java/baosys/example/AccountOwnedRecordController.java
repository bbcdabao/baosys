package baosys.example;

import baosys.common.api.ApiResponse;
import baosys.common.resource.security.JwtAccountId;
import baosys.common.web.TraceIds;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

/**
 * 可执行的业务归属示例：只依赖公共契约和自己的表，不查询 Manager 账户或会话。
 * 仅在身份集成测试中导入，不进入应用产物；完整子系统接入由 T09 演示。
 */
@RestController
@RequestMapping("/identity-example/records")
public class AccountOwnedRecordController {
    private final JdbcTemplate jdbc;

    public AccountOwnedRecordController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record CreateRecord(@NotBlank String body) {}

    @PostMapping
    public ApiResponse<Void> create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreateRecord request) {
        long ownerId = JwtAccountId.require(jwt);
        jdbc.update("INSERT INTO identity_example_record(owner_id, body) VALUES (?, ?)", ownerId, request.body());
        return ApiResponse.success(TraceIds.current());
    }

    @GetMapping
    public ApiResponse<List<String>> list(@AuthenticationPrincipal Jwt jwt) {
        long ownerId = JwtAccountId.require(jwt);
        var records = jdbc.queryForList(
            "SELECT body FROM identity_example_record WHERE owner_id=? ORDER BY id", String.class, ownerId);
        return ApiResponse.success(records, TraceIds.current());
    }
}
