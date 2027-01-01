package io.github.joeyzhou.deeptutor.provider;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import io.github.joeyzhou.deeptutor.academic.AcademicAccessGuard;
import io.github.joeyzhou.deeptutor.academic.AuthUser;
import io.github.joeyzhou.deeptutor.common.BizException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * 机构级可复用 LLM / 语音 Provider 连接池管理服务：
 * 支持显式 baseUrl 与国内/国际端点预设，避免硬编码单一域名；所有 API Key 对外严格脱敏。
 */
@Service
public class ProviderConnectionService {

    private final ProviderConnectionMapper connectionMapper;
    private final AcademicAccessGuard accessGuard;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public ProviderConnectionService(
            ProviderConnectionMapper connectionMapper,
            AcademicAccessGuard accessGuard,
            ObjectMapper objectMapper,
            Clock clock) {
        this.connectionMapper = connectionMapper;
        this.accessGuard = accessGuard;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    public List<ProviderPresets.ProviderPreset> listPresets() {
        return ProviderPresets.all();
    }

    public List<ProviderConnectionView> listConnections(AuthUser actor) {
        accessGuard.requireInstructorOrAdmin(actor);
        return connectionMapper.selectList(new LambdaQueryWrapper<ProviderConnectionEntity>()
                        .eq(ProviderConnectionEntity::getInstitutionId, actor.institutionId())
                        .orderByDesc(ProviderConnectionEntity::getIsDefault)
                        .orderByAsc(ProviderConnectionEntity::getPurpose)
                        .orderByDesc(ProviderConnectionEntity::getId))
                .stream()
                .map(this::toView)
                .toList();
    }

    @Transactional
    public ProviderConnectionView createConnection(AuthUser actor, CreateProviderRequest req) {
        accessGuard.requireInstructorOrAdmin(actor);
        String name = requireNonBlank(req.name(), "连接名称不能为空");
        String providerType = req.providerType() == null || req.providerType().isBlank()
                ? "CUSTOM" : req.providerType().strip().toUpperCase(Locale.ROOT);
        ProviderPresets.ProviderPreset preset = ProviderPresets.findByType(providerType);
        String rawBaseUrl = (req.baseUrl() == null || req.baseUrl().isBlank()) && preset != null
                ? preset.defaultBaseUrl() : req.baseUrl();
        String baseUrl = ProviderPresets.normalizeBaseUrl(rawBaseUrl);
        String defaultModel = (req.defaultModel() == null || req.defaultModel().isBlank()) && preset != null
                ? preset.defaultModel() : requireNonBlank(req.defaultModel(), "默认模型不能为空");
        String purpose = ProviderPresets.normalizePurpose(req.purpose());
        String region = ProviderPresets.inferRegion(providerType, baseUrl, req.region());
        int timeoutSec = clampTimeout(req.timeoutSeconds());
        boolean makeDefault = Boolean.TRUE.equals(req.isDefault());
        boolean enabled = req.enabled() == null || req.enabled();

        Long dup = connectionMapper.selectCount(new LambdaQueryWrapper<ProviderConnectionEntity>()
                .eq(ProviderConnectionEntity::getInstitutionId, actor.institutionId())
                .eq(ProviderConnectionEntity::getName, name));
        if (dup != null && dup > 0) {
            throw BizException.badRequest("PROVIDER_NAME_EXISTS", "同机构下已存在同名连接: " + name);
        }

        if (makeDefault) {
            clearDefaultForPurpose(actor.institutionId(), purpose);
        }

        LocalDateTime now = nowSeconds();
        ProviderConnectionEntity entity = new ProviderConnectionEntity();
        entity.setInstitutionId(actor.institutionId());
        entity.setName(name);
        entity.setProviderType(providerType);
        entity.setRegion(region);
        entity.setBaseUrl(baseUrl);
        entity.setApiKey(req.apiKey() == null ? "" : req.apiKey().strip());
        entity.setDefaultModel(defaultModel);
        entity.setPurpose(purpose);
        entity.setIsDefault(makeDefault);
        entity.setEnabled(enabled);
        entity.setTimeoutSeconds(timeoutSec);
        entity.setLastCheckStatus("UNCHECKED");
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        connectionMapper.insert(entity);
        return toView(entity);
    }

    @Transactional
    public ProviderConnectionView updateConnection(AuthUser actor, Long id, UpdateProviderRequest req) {
        accessGuard.requireInstructorOrAdmin(actor);
        ProviderConnectionEntity entity = requireInInstitution(actor, id);

        if (req.name() != null && !req.name().isBlank()) {
            String newName = req.name().strip();
            if (!newName.equals(entity.getName())) {
                Long dup = connectionMapper.selectCount(new LambdaQueryWrapper<ProviderConnectionEntity>()
                        .eq(ProviderConnectionEntity::getInstitutionId, actor.institutionId())
                        .eq(ProviderConnectionEntity::getName, newName)
                        .ne(ProviderConnectionEntity::getId, id));
                if (dup != null && dup > 0) {
                    throw BizException.badRequest("PROVIDER_NAME_EXISTS", "同机构下已存在同名连接: " + newName);
                }
                entity.setName(newName);
            }
        }
        if (req.providerType() != null && !req.providerType().isBlank()) {
            entity.setProviderType(req.providerType().strip().toUpperCase(Locale.ROOT));
        }
        if (req.baseUrl() != null && !req.baseUrl().isBlank()) {
            entity.setBaseUrl(ProviderPresets.normalizeBaseUrl(req.baseUrl()));
        }
        if (req.region() != null && !req.region().isBlank()) {
            entity.setRegion(req.region().strip().toUpperCase(Locale.ROOT));
        } else {
            entity.setRegion(ProviderPresets.inferRegion(entity.getProviderType(), entity.getBaseUrl(), null));
        }
        // apiKey 为 null 时保留原凭据，防止前端编辑名称/模型时误清空密钥
        if (req.apiKey() != null) {
            entity.setApiKey(req.apiKey().strip());
        }
        if (req.defaultModel() != null && !req.defaultModel().isBlank()) {
            entity.setDefaultModel(req.defaultModel().strip());
        }
        if (req.purpose() != null && !req.purpose().isBlank()) {
            entity.setPurpose(ProviderPresets.normalizePurpose(req.purpose()));
        }
        if (req.timeoutSeconds() != null) {
            entity.setTimeoutSeconds(clampTimeout(req.timeoutSeconds()));
        }
        if (req.enabled() != null) {
            entity.setEnabled(req.enabled());
        }
        if (Boolean.TRUE.equals(req.isDefault())) {
            clearDefaultForPurpose(actor.institutionId(), entity.getPurpose());
            entity.setIsDefault(true);
        } else if (Boolean.FALSE.equals(req.isDefault())) {
            entity.setIsDefault(false);
        }
        entity.setUpdatedAt(nowSeconds());
        connectionMapper.updateById(entity);
        return toView(entity);
    }

    @Transactional
    public ProviderConnectionView setDefault(AuthUser actor, Long id) {
        accessGuard.requireInstructorOrAdmin(actor);
        ProviderConnectionEntity entity = requireInInstitution(actor, id);
        clearDefaultForPurpose(actor.institutionId(), entity.getPurpose());
        entity.setIsDefault(true);
        entity.setEnabled(true);
        entity.setUpdatedAt(nowSeconds());
        connectionMapper.updateById(entity);
        return toView(entity);
    }

    @Transactional
    public void deleteConnection(AuthUser actor, Long id) {
        accessGuard.requireInstructorOrAdmin(actor);
        ProviderConnectionEntity entity = requireInInstitution(actor, id);
        connectionMapper.deleteById(entity.getId());
    }

    /**
     * 校验指定连接端点连通性（轻量请求 /models），并持久化最近检测状态与耗时。
     */
    @Transactional
    public ConnectivityCheckResult checkConnectivity(AuthUser actor, Long id) {
        accessGuard.requireInstructorOrAdmin(actor);
        ProviderConnectionEntity entity = requireInInstitution(actor, id);

        String endpoint = ProviderPresets.resolveOpenAiEndpoint(entity.getBaseUrl(), "/v1/models");
        int timeoutSec = clampTimeout(entity.getTimeoutSeconds());
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(Math.min(5, timeoutSec)));
        factory.setReadTimeout(Duration.ofSeconds(Math.min(10, timeoutSec)));
        RestClient client = RestClient.builder().requestFactory(factory).build();

        long startedNs = System.nanoTime();
        String status;
        int httpStatus = 0;
        int modelCount = 0;
        String detail;

        try {
            RestClient.RequestHeadersSpec<?> req = client.get().uri(endpoint);
            if (entity.getApiKey() != null && !entity.getApiKey().isBlank()) {
                req.header("Authorization", "Bearer " + entity.getApiKey().strip());
            }
            ResponseEntity<String> resp = req.retrieve().toEntity(String.class);
            httpStatus = resp.getStatusCode().value();
            String body = resp.getBody();
            if (body != null && !body.isBlank()) {
                JsonNode root = objectMapper.readTree(body);
                JsonNode data = root.path("data");
                if (data.isArray()) {
                    modelCount = data.size();
                }
            }
            status = "OK";
            detail = modelCount > 0
                    ? "连通正常，返回 " + modelCount + " 个可用模型"
                    : "连通正常（HTTP " + httpStatus + "）";
        } catch (HttpStatusCodeException ex) {
            httpStatus = ex.getStatusCode().value();
            status = "FAILED";
            detail = "端点返回 HTTP " + httpStatus + "，请核对 API Key 或域名区域";
        } catch (RuntimeException ex) {
            status = "FAILED";
            detail = "连接失败：" + compactMessage(ex.getMessage());
        }

        int latencyMs = (int) Math.max(0L, (System.nanoTime() - startedNs) / 1_000_000L);
        LocalDateTime now = nowSeconds();
        entity.setLastCheckStatus(status);
        entity.setLastCheckLatencyMs(latencyMs);
        entity.setLastCheckMessage(detail);
        entity.setLastCheckedAt(now);
        entity.setUpdatedAt(now);
        connectionMapper.updateById(entity);

        return new ConnectivityCheckResult(
                entity.getId(),
                endpoint,
                status,
                httpStatus,
                latencyMs,
                modelCount,
                detail,
                now.toString()
        );
    }

    /**
     * 解析机构当前启用的默认连接（供对话/语音模块运行时无缝复用，无配置则返回 empty 回退环境变量）。
     */
    public Optional<ResolvedProviderConfig> resolveDefault(Long institutionId, String purpose) {
        if (institutionId == null) {
            return Optional.empty();
        }
        String normalizedPurpose = ProviderPresets.normalizePurpose(purpose);
        List<ProviderConnectionEntity> candidates = connectionMapper.selectList(
                new LambdaQueryWrapper<ProviderConnectionEntity>()
                        .eq(ProviderConnectionEntity::getInstitutionId, institutionId)
                        .eq(ProviderConnectionEntity::getPurpose, normalizedPurpose)
                        .eq(ProviderConnectionEntity::getEnabled, true)
                        .eq(ProviderConnectionEntity::getIsDefault, true)
                        .orderByDesc(ProviderConnectionEntity::getId));
        if (candidates.isEmpty()) {
            return Optional.empty();
        }
        ProviderConnectionEntity entity = candidates.getFirst();
        if (entity.getApiKey() == null || entity.getApiKey().isBlank()) {
            return Optional.empty();
        }
        return Optional.of(new ResolvedProviderConfig(
                entity.getId(),
                entity.getName(),
                entity.getProviderType(),
                entity.getRegion(),
                entity.getBaseUrl(),
                entity.getApiKey(),
                entity.getDefaultModel(),
                clampTimeout(entity.getTimeoutSeconds())
        ));
    }

    private void clearDefaultForPurpose(Long institutionId, String purpose) {
        connectionMapper.update(null, new LambdaUpdateWrapper<ProviderConnectionEntity>()
                .eq(ProviderConnectionEntity::getInstitutionId, institutionId)
                .eq(ProviderConnectionEntity::getPurpose, purpose)
                .eq(ProviderConnectionEntity::getIsDefault, true)
                .set(ProviderConnectionEntity::getIsDefault, false));
    }

    private ProviderConnectionEntity requireInInstitution(AuthUser actor, Long id) {
        ProviderConnectionEntity entity = connectionMapper.selectById(id);
        if (entity == null) {
            throw BizException.notFound("PROVIDER_NOT_FOUND", "模型连接配置不存在");
        }
        accessGuard.requireInstitutionMatch(actor, entity.getInstitutionId());
        return entity;
    }

    private ProviderConnectionView toView(ProviderConnectionEntity e) {
        boolean hasKey = e.getApiKey() != null && !e.getApiKey().isBlank();
        return new ProviderConnectionView(
                e.getId(),
                e.getInstitutionId(),
                e.getName(),
                e.getProviderType(),
                e.getRegion(),
                e.getBaseUrl(),
                hasKey,
                ProviderPresets.maskApiKey(e.getApiKey()),
                e.getDefaultModel(),
                e.getPurpose(),
                Boolean.TRUE.equals(e.getIsDefault()),
                Boolean.TRUE.equals(e.getEnabled()),
                clampTimeout(e.getTimeoutSeconds()),
                e.getLastCheckStatus() == null ? "UNCHECKED" : e.getLastCheckStatus(),
                e.getLastCheckLatencyMs(),
                e.getLastCheckMessage() == null ? "" : e.getLastCheckMessage(),
                e.getLastCheckedAt() == null ? "" : e.getLastCheckedAt().toString()
        );
    }

    private LocalDateTime nowSeconds() {
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS);
    }

    private static int clampTimeout(Integer raw) {
        if (raw == null) {
            return 20;
        }
        return Math.max(2, Math.min(120, raw));
    }

    private static String requireNonBlank(String value, String msg) {
        if (value == null || value.isBlank()) {
            throw BizException.badRequest("INVALID_PROVIDER_INPUT", msg);
        }
        return value.strip();
    }

    private static String compactMessage(String raw) {
        if (raw == null || raw.isBlank()) {
            return "网络不可达或超时";
        }
        String clean = raw.strip().replaceAll("\\s+", " ");
        return clean.length() > 120 ? clean.substring(0, 120) : clean;
    }

    public record CreateProviderRequest(
            String name,
            String providerType,
            String region,
            String baseUrl,
            String apiKey,
            String defaultModel,
            String purpose,
            Boolean isDefault,
            Boolean enabled,
            Integer timeoutSeconds) {
    }

    public record UpdateProviderRequest(
            String name,
            String providerType,
            String region,
            String baseUrl,
            String apiKey,
            String defaultModel,
            String purpose,
            Boolean isDefault,
            Boolean enabled,
            Integer timeoutSeconds) {
    }

    public record ProviderConnectionView(
            Long id,
            Long institutionId,
            String name,
            String providerType,
            String region,
            String baseUrl,
            boolean hasApiKey,
            String apiKeyPreview,
            String defaultModel,
            String purpose,
            boolean isDefault,
            boolean enabled,
            int timeoutSeconds,
            String lastCheckStatus,
            Integer lastCheckLatencyMs,
            String lastCheckMessage,
            String lastCheckedAt) {
    }

    public record ConnectivityCheckResult(
            Long id,
            String endpoint,
            String status,
            int httpStatus,
            int latencyMs,
            int modelCount,
            String message,
            String checkedAt) {
    }

    public record ResolvedProviderConfig(
            Long id,
            String name,
            String providerType,
            String region,
            String baseUrl,
            String apiKey,
            String defaultModel,
            int timeoutSeconds) {
    }
}
