package baosys.ai.app.controllers;

import baosys.ai.api.module.responses.LookupCandidate;
import baosys.ai.api.module.responses.WorkflowWidgetField;
import baosys.ai.app.services.InternalExecutorService;
import baosys.common.api.ApiResponse;
import baosys.common.web.TraceIds;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 面向 Python LangGraph 执行面（{@code baosys-ai-runtime}）的内部受控回调控制器。
 *
 * <p>受 {@link baosys.ai.infra.runtime.InternalRuntimeSecurityConfig} 保护，
 * 仅允许持有有效 {@code X-Internal-Token} 的内网服务调用；
 * 下游业务用户的 Bearer JWT 通过 {@code X-User-Authorization} 头透传，绝不打印到日志。</p>
 */
@RestController
@RequestMapping("/internal/v1/executor")
public class InternalExecutorController {

    public static final String HEADER_USER_AUTHORIZATION = "X-User-Authorization";

    private final InternalExecutorService executorService;

    public InternalExecutorController(InternalExecutorService executorService) {
        this.executorService = executorService;
    }

    @PostMapping("/template-steps")
    public ApiResponse<InternalExecutorService.TemplateExecutionResult> executeTemplateSteps(
        @RequestHeader(name = HEADER_USER_AUTHORIZATION, required = false) String userAuthorization,
        @RequestBody InternalExecutorService.TemplateExecutionCommand command
    ) {
        String bearerToken = extractBearerToken(userAuthorization);
        return ApiResponse.success(
            executorService.executeTemplateSteps(command, bearerToken),
            TraceIds.current()
        );
    }

    @PostMapping("/http")
    public ApiResponse<InternalExecutorService.HttpExecutionResult> executeHttp(
        @RequestHeader(name = HEADER_USER_AUTHORIZATION, required = false) String userAuthorization,
        @RequestBody InternalExecutorService.HttpExecutionCommand command
    ) {
        String bearerToken = extractBearerToken(userAuthorization);
        return ApiResponse.success(
            executorService.executeTargetHttp(command, bearerToken),
            TraceIds.current()
        );
    }

    @PostMapping("/widget-options")
    public ApiResponse<List<WorkflowWidgetField>> loadWidgetOptions(
        @RequestHeader(name = HEADER_USER_AUTHORIZATION, required = false) String userAuthorization,
        @RequestBody WidgetOptionsRequest request
    ) {
        String bearerToken = extractBearerToken(userAuthorization);
        return ApiResponse.success(
            executorService.loadWidgetFields(
                request.templateId(),
                request.slotKeys(),
                request.currentValues(),
                bearerToken
            ),
            TraceIds.current()
        );
    }

    @PostMapping("/lookup-candidates")
    public ApiResponse<List<LookupCandidate>> executeLookup(
        @RequestHeader(name = HEADER_USER_AUTHORIZATION, required = false) String userAuthorization,
        @RequestBody InternalExecutorService.LookupCommand command
    ) {
        String bearerToken = extractBearerToken(userAuthorization);
        return ApiResponse.success(
            executorService.executeLookup(command, bearerToken),
            TraceIds.current()
        );
    }

    private static String extractBearerToken(String headerValue) {
        if (headerValue == null || headerValue.isBlank()) {
            return null;
        }
        String trimmed = headerValue.trim();
        if (trimmed.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return trimmed.substring(7).trim();
        }
        return trimmed;
    }

    /**
     * 动态小组件字段加载请求载荷。
     */
    public record WidgetOptionsRequest(
        long templateId,
        List<String> slotKeys,
        Map<String, Object> currentValues
    ) {}
}
