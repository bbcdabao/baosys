package baosys.ai.app.services;

import baosys.ai.app.error.AiBusinessException;
import baosys.ai.api.module.payloads.CreateTargetServiceRequest;
import baosys.ai.api.module.payloads.TargetAuthMode;
import baosys.ai.api.module.payloads.UpdateTargetServiceRequest;
import baosys.ai.api.module.responses.TargetServiceResponse;
import baosys.ai.infra.http.SafeUrlValidator;
import baosys.ai.infra.persistence.TargetServiceEntity;
import baosys.ai.infra.persistence.TargetServiceRepository;
import baosys.common.api.PageResponse;
import java.util.List;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 下游目标服务白名单应用服务。
 */
@Service
public class TargetServiceAppService {

    private final TargetServiceRepository repository;

    public TargetServiceAppService(TargetServiceRepository repository) {
        this.repository = repository;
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
                .map(TargetServiceAppService::toResponse)
                .toList();
        return PageResponse.of(items, total, page, size);
    }

    public TargetServiceResponse getById(long id) {
        return toResponse(requireById(id));
    }

    @Transactional
    public TargetServiceResponse create(long accountId, CreateTargetServiceRequest request) {
        String serviceCode = request.serviceCode().trim();
        String normalizedBaseUrl = SafeUrlValidator.normalizeHttpBaseUrl(
            request.baseUrl(),
            "目标服务基址"
        );
        if (repository.existsByServiceCode(serviceCode)) {
            throw new AiBusinessException(
                HttpStatus.CONFLICT,
                "AI_409_002",
                "目标服务编码已存在: " + serviceCode
            );
        }
        TargetAuthMode authMode = request.defaultAuthMode() == null
            ? TargetAuthMode.USER_JWT_PASSTHROUGH
            : request.defaultAuthMode();
        int timeoutMs = request.timeoutMs() == null ? 10_000 : request.timeoutMs();
        boolean enabled = request.enabled() == null || request.enabled();

        TargetServiceEntity toInsert = new TargetServiceEntity(
            0L,
            serviceCode,
            request.name().trim(),
            request.systemCode().trim(),
            normalizedBaseUrl,
            authMode,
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
                "目标服务编码已存在: " + serviceCode
            );
        }
    }

    @Transactional
    public TargetServiceResponse update(long id, UpdateTargetServiceRequest request) {
        TargetServiceEntity existing = requireById(id);
        String normalizedBaseUrl = SafeUrlValidator.normalizeHttpBaseUrl(
            request.baseUrl(),
            "目标服务基址"
        );
        TargetAuthMode authMode = request.defaultAuthMode() == null
            ? existing.defaultAuthMode()
            : request.defaultAuthMode();
        int timeoutMs = request.timeoutMs() == null ? existing.timeoutMs() : request.timeoutMs();
        boolean enabled = request.enabled() == null ? existing.enabled() : request.enabled();

        TargetServiceEntity updated = new TargetServiceEntity(
            existing.id(),
            existing.serviceCode(),
            request.name().trim(),
            request.systemCode().trim(),
            normalizedBaseUrl,
            authMode,
            timeoutMs,
            enabled,
            existing.createdBy(),
            existing.createdAt(),
            existing.updatedAt()
        );
        return toResponse(repository.update(updated));
    }

    @Transactional
    public void delete(long id) {
        try {
            int deleted = repository.deleteById(id);
            if (deleted == 0) {
                throw new AiBusinessException(
                    HttpStatus.NOT_FOUND,
                    "AI_404_002",
                    "目标服务不存在"
                );
            }
        } catch (DataIntegrityViolationException ex) {
            throw new AiBusinessException(
                HttpStatus.CONFLICT,
                "AI_409_003",
                "该目标服务已被接口模板引用，无法删除"
            );
        }
    }

    private TargetServiceEntity requireById(long id) {
        return repository.findById(id).orElseThrow(() -> new AiBusinessException(
            HttpStatus.NOT_FOUND,
            "AI_404_002",
            "目标服务不存在"
        ));
    }

    private static TargetServiceResponse toResponse(TargetServiceEntity entity) {
        return new TargetServiceResponse(
            entity.id(),
            entity.serviceCode(),
            entity.name(),
            entity.systemCode(),
            entity.baseUrl(),
            entity.defaultAuthMode(),
            entity.timeoutMs(),
            entity.enabled(),
            entity.createdBy(),
            entity.createdAt(),
            entity.updatedAt()
        );
    }
}
