package baosys.ai.app.services;

import baosys.ai.api.module.payloads.CreateTargetServiceRequest;
import baosys.ai.api.module.payloads.TargetAuthMode;
import baosys.ai.api.module.payloads.TargetResponseProtocol;
import baosys.ai.api.module.payloads.TargetRouteMode;
import baosys.ai.api.module.payloads.UpdateTargetServiceRequest;
import baosys.ai.api.module.responses.DiscoveredServicesResponse;
import baosys.ai.api.module.responses.TargetServiceResponse;
import baosys.ai.api.module.responses.TargetServiceTestResponse;
import baosys.ai.app.error.AiBusinessException;
import baosys.ai.infra.crypto.AesGcmCryptoService;
import baosys.ai.infra.crypto.AiCryptoProperties;
import baosys.ai.infra.http.SafeUrlValidator;
import baosys.ai.infra.outbound.AiOutboundProperties;
import baosys.ai.infra.outbound.OutboundEndpointResolver;
import baosys.ai.infra.outbound.OutboundPathGuard;
import baosys.ai.infra.outbound.OutboundStaticHeaderService;
import baosys.ai.infra.persistence.TargetServiceEntity;
import baosys.ai.infra.persistence.TargetServiceRepository;
import baosys.ai.infra.template.TargetApiExecutor;
import baosys.common.api.PageResponse;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * AI 出站配置（原下游目标服务白名单）应用服务。
 */
@Service
public class TargetServiceAppService {

    private final TargetServiceRepository repository;
    private final OutboundStaticHeaderService staticHeaderService;
    private final OutboundEndpointResolver endpointResolver;
    private final TargetApiExecutor targetApiExecutor;
    private final AiOutboundProperties outboundProperties;

    public TargetServiceAppService(TargetServiceRepository repository) {
        this(
            repository,
            new OutboundStaticHeaderService(
                new AesGcmCryptoService(new AiCryptoProperties()),
                JsonMapper.builder().build()
            ),
            OutboundEndpointResolver.staticOnly(),
            new TargetApiExecutor(null, JsonMapper.builder().build()),
            new AiOutboundProperties()
        );
    }

    @Autowired
    public TargetServiceAppService(
        TargetServiceRepository repository,
        OutboundStaticHeaderService staticHeaderService,
        OutboundEndpointResolver endpointResolver,
        TargetApiExecutor targetApiExecutor,
        AiOutboundProperties outboundProperties
    ) {
        this.repository = repository;
        this.staticHeaderService = staticHeaderService;
        this.endpointResolver = endpointResolver;
        this.targetApiExecutor = targetApiExecutor;
        this.outboundProperties = outboundProperties == null
            ? new AiOutboundProperties()
            : outboundProperties;
    }

    public PageResponse<TargetServiceResponse> list(
        String systemCode,
        String keyword,
        Boolean enabled,
        int page,
        int size
    ) {
        int offset = Math.multiplyExact(page, size);
        long total = repository.count(systemCode, keyword, enabled);
        List<TargetServiceResponse> items = total == 0L
            ? List.of()
            : repository.findPage(systemCode, keyword, enabled, offset, size)
                .stream()
                .map(this::toResponse)
                .toList();
        return PageResponse.of(items, total, page, size);
    }

    public DiscoveredServicesResponse listDiscoveredServices() {
        return endpointResolver.listDiscoveredServices();
    }

    public TargetServiceResponse getById(long id) {
        return toResponse(requireById(id));
    }

    @Transactional
    public TargetServiceResponse create(long accountId, CreateTargetServiceRequest request) {
        String serviceCode = request.serviceCode().trim();
        if (repository.existsByServiceCode(serviceCode)) {
            throw new AiBusinessException(
                HttpStatus.CONFLICT,
                "AI_409_002",
                "出站服务编码已存在: " + serviceCode
            );
        }

        RouteFields route = resolveRouteFields(
            request.routeMode(),
            request.baseUrl(),
            request.discoveryServiceId(),
            request.discoveryScheme(),
            request.contextPath()
        );
        TargetAuthMode authMode = request.defaultAuthMode() == null
            ? TargetAuthMode.USER_JWT_PASSTHROUGH
            : request.defaultAuthMode();
        OutboundStaticHeaderService.EncryptedStaticHeaders encryptedHeaders =
            staticHeaderService.encryptAndMask(request.staticHeaders());

        TargetResponseProtocol protocol = request.responseProtocol() == null
            ? TargetResponseProtocol.BAOSYS_STANDARD
            : request.responseProtocol();
        String successCodes = normalizeSuccessCodes(protocol, request.successCodes());
        List<String> allowedPrefixes = OutboundPathGuard.normalizeAllowedPathPrefixes(
            request.allowedPathPrefixes()
        );
        String healthCheckPath = OutboundPathGuard.normalizeHealthCheckPath(request.healthCheckPath());
        String description = normalizeOptionalText(request.description());
        int timeoutMs = request.timeoutMs() == null ? 10_000 : request.timeoutMs();
        boolean enabled = request.enabled() == null || request.enabled();

        TargetServiceEntity toInsert = new TargetServiceEntity(
            0L,
            serviceCode,
            request.name().trim(),
            request.systemCode().trim(),
            route.routeMode(),
            route.baseUrl(),
            route.discoveryServiceId(),
            route.discoveryScheme(),
            route.contextPath(),
            authMode,
            encryptedHeaders.ciphertext(),
            encryptedHeaders.maskJson(),
            protocol,
            successCodes,
            staticHeaderService.serializeAllowedPathPrefixes(allowedPrefixes),
            healthCheckPath,
            description,
            timeoutMs,
            enabled,
            accountId,
            null,
            null
        );
        try {
            return toResponse(repository.insert(toInsert));
        } catch (DataIntegrityViolationException ex) {
            throw new AiBusinessException(
                HttpStatus.CONFLICT,
                "AI_409_002",
                "出站服务编码已存在: " + serviceCode
            );
        }
    }

    @Transactional
    public TargetServiceResponse update(long id, UpdateTargetServiceRequest request) {
        TargetServiceEntity existing = requireById(id);

        TargetRouteMode requestedMode = request.routeMode() == null
            ? existing.effectiveRouteMode()
            : request.routeMode();
        RouteFields route = resolveRouteFields(
            requestedMode,
            request.baseUrl(),
            request.discoveryServiceId(),
            request.discoveryScheme() == null ? existing.discoveryScheme() : request.discoveryScheme(),
            request.contextPath()
        );

        TargetAuthMode authMode = request.defaultAuthMode() == null
            ? existing.defaultAuthMode()
            : request.defaultAuthMode();

        String ciphertext;
        String maskJson;
        if (Boolean.TRUE.equals(request.clearStaticHeaders())) {
            ciphertext = null;
            maskJson = "{}";
        } else if (request.staticHeaders() != null && !request.staticHeaders().isEmpty()) {
            OutboundStaticHeaderService.EncryptedStaticHeaders encrypted =
                staticHeaderService.encryptAndMask(request.staticHeaders());
            ciphertext = encrypted.ciphertext();
            maskJson = encrypted.maskJson();
        } else {
            ciphertext = existing.staticHeadersCiphertext();
            maskJson = existing.staticHeadersMaskJson() == null ? "{}" : existing.staticHeadersMaskJson();
        }

        TargetResponseProtocol protocol = request.responseProtocol() == null
            ? existing.effectiveResponseProtocol()
            : request.responseProtocol();
        String rawSuccessCodes = request.successCodes() == null && request.responseProtocol() == null
            ? existing.successCodes()
            : request.successCodes();
        String successCodes = normalizeSuccessCodes(protocol, rawSuccessCodes);

        String allowedPrefixesJson = request.allowedPathPrefixes() == null
            ? existing.allowedPathPrefixesJson()
            : staticHeaderService.serializeAllowedPathPrefixes(
                OutboundPathGuard.normalizeAllowedPathPrefixes(request.allowedPathPrefixes())
            );
        String healthCheckPath = request.healthCheckPath() == null
            ? existing.healthCheckPath()
            : OutboundPathGuard.normalizeHealthCheckPath(request.healthCheckPath());
        String description = request.description() == null
            ? existing.description()
            : normalizeOptionalText(request.description());

        int timeoutMs = request.timeoutMs() == null ? existing.timeoutMs() : request.timeoutMs();
        boolean enabled = request.enabled() == null ? existing.enabled() : request.enabled();

        TargetServiceEntity updated = new TargetServiceEntity(
            existing.id(),
            existing.serviceCode(),
            request.name().trim(),
            request.systemCode().trim(),
            route.routeMode(),
            route.baseUrl(),
            route.discoveryServiceId(),
            route.discoveryScheme(),
            route.contextPath(),
            authMode,
            ciphertext,
            maskJson,
            protocol,
            successCodes,
            allowedPrefixesJson,
            healthCheckPath,
            description,
            timeoutMs,
            enabled,
            existing.createdBy(),
            existing.createdAt(),
            existing.updatedAt()
        );
        return toResponse(repository.update(updated));
    }

    @Transactional
    public TargetServiceResponse setEnabled(long id, boolean enabled) {
        TargetServiceEntity updated = repository.updateEnabled(id, enabled)
            .orElseThrow(() -> new AiBusinessException(
                HttpStatus.NOT_FOUND,
                "AI_404_002",
                "出站服务配置不存在"
            ));
        return toResponse(updated);
    }

    /**
     * 执行一次只读连通性探活（在事务外运行，避免网络 IO 占用数据库连接）。
     */
    public TargetServiceTestResponse testConnectivity(long id) {
        TargetServiceEntity service = requireById(id);
        OutboundEndpointResolver.ResolvedEndpoint endpoint;
        try {
            endpoint = endpointResolver.resolveBaseUrl(service);
        } catch (AiBusinessException ex) {
            return new TargetServiceTestResponse(
                false,
                service.effectiveRouteMode(),
                service.displayEndpoint(),
                service.effectiveRouteMode() == TargetRouteMode.SERVICE_DISCOVERY ? 0 : null,
                null,
                0,
                ex.getMessage()
            );
        }

        String probePath = service.healthCheckPath();
        String probeUrl = (probePath == null || probePath.isBlank())
            ? endpoint.baseUrl()
            : endpoint.baseUrl() + probePath;

        Map<String, String> staticHeaders = service.defaultAuthMode() == TargetAuthMode.STATIC_HEADER
            ? staticHeaderService.decryptHeaders(service.staticHeadersCiphertext())
            : Map.of();

        int probeTimeout = Math.min(service.timeoutMs(), outboundProperties.getProbeTimeoutMs());
        TargetApiExecutor.ProbeResult probe = targetApiExecutor.probeEndpoint(
            probeUrl,
            staticHeaders,
            probeTimeout
        );
        return new TargetServiceTestResponse(
            probe.reachable(),
            endpoint.routeMode(),
            probeUrl,
            endpoint.discoveredInstanceCount(),
            probe.httpStatus(),
            probe.latencyMs(),
            probe.message()
        );
    }

    @Transactional
    public void delete(long id) {
        try {
            int deleted = repository.deleteById(id);
            if (deleted == 0) {
                throw new AiBusinessException(
                    HttpStatus.NOT_FOUND,
                    "AI_404_002",
                    "出站服务配置不存在"
                );
            }
        } catch (DataIntegrityViolationException ex) {
            throw new AiBusinessException(
                HttpStatus.CONFLICT,
                "AI_409_003",
                "该出站服务已被接口模板引用，无法删除"
            );
        }
    }

    private TargetServiceEntity requireById(long id) {
        return repository.findById(id).orElseThrow(() -> new AiBusinessException(
            HttpStatus.NOT_FOUND,
            "AI_404_002",
            "出站服务配置不存在"
        ));
    }

    private RouteFields resolveRouteFields(
        TargetRouteMode requestedMode,
        String baseUrl,
        String discoveryServiceId,
        String discoveryScheme,
        String contextPath
    ) {
        TargetRouteMode mode = requestedMode == null ? TargetRouteMode.STATIC_URL : requestedMode;
        if (mode == TargetRouteMode.STATIC_URL) {
            String normalizedBaseUrl = SafeUrlValidator.normalizeHttpBaseUrl(baseUrl, "出站服务基址");
            return new RouteFields(TargetRouteMode.STATIC_URL, normalizedBaseUrl, null, "http", null);
        }
        String normalizedServiceId = OutboundEndpointResolver.normalizeDiscoveryServiceId(discoveryServiceId);
        String normalizedScheme = OutboundEndpointResolver.normalizeDiscoveryScheme(discoveryScheme);
        String normalizedContext = OutboundPathGuard.normalizeContextPath(contextPath);
        return new RouteFields(
            TargetRouteMode.SERVICE_DISCOVERY,
            null,
            normalizedServiceId,
            normalizedScheme,
            normalizedContext
        );
    }

    private static String normalizeSuccessCodes(TargetResponseProtocol protocol, String rawSuccessCodes) {
        if (protocol != TargetResponseProtocol.CUSTOM_SUCCESS_CODE) {
            return null;
        }
        if (rawSuccessCodes == null || rawSuccessCodes.isBlank()) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_117",
                "自定义成功码协议必须填写至少一个成功码（如 0,200,OK）"
            );
        }
        Set<String> codes = new LinkedHashSet<>();
        for (String token : rawSuccessCodes.split(",")) {
            String trimmed = token.trim();
            if (!trimmed.isEmpty()) {
                codes.add(trimmed);
            }
        }
        if (codes.isEmpty()) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_117",
                "自定义成功码协议必须填写至少一个有效成功码"
            );
        }
        return String.join(",", codes);
    }

    private static String normalizeOptionalText(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return raw.trim();
    }

    private TargetServiceResponse toResponse(TargetServiceEntity entity) {
        return new TargetServiceResponse(
            entity.id(),
            entity.serviceCode(),
            entity.name(),
            entity.systemCode(),
            entity.effectiveRouteMode(),
            entity.baseUrl(),
            entity.discoveryServiceId(),
            entity.discoveryScheme() == null ? "http" : entity.discoveryScheme(),
            entity.contextPath(),
            entity.displayEndpoint(),
            entity.defaultAuthMode(),
            entity.hasStaticHeaders(),
            staticHeaderService.parseMaskMap(entity.staticHeadersMaskJson()),
            entity.effectiveResponseProtocol(),
            entity.successCodes(),
            staticHeaderService.parseAllowedPathPrefixes(entity.allowedPathPrefixesJson()),
            entity.healthCheckPath(),
            entity.description(),
            entity.timeoutMs(),
            entity.enabled(),
            entity.createdBy(),
            entity.createdAt(),
            entity.updatedAt()
        );
    }

    private record RouteFields(
        TargetRouteMode routeMode,
        String baseUrl,
        String discoveryServiceId,
        String discoveryScheme,
        String contextPath
    ) {}
}
