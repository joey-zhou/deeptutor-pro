package io.github.joeyzhou.deeptutor.provider;

import io.github.joeyzhou.deeptutor.common.BizException;

import java.net.URI;
import java.util.List;
import java.util.Locale;

/**
 * 国内/国际端点预设与 URL 规范化工具，避免硬编码单一模型服务域名。
 */
public final class ProviderPresets {

    private static final List<ProviderPreset> PRESETS = List.of(
            new ProviderPreset("SILICONFLOW_CN", "SiliconFlow（国内）", "CN",
                    "https://api.siliconflow.cn/v1", "Qwen/Qwen2.5-72B-Instruct", "硅基流动中国大陆端点"),
            new ProviderPreset("SILICONFLOW_INTL", "SiliconFlow（国际）", "GLOBAL",
                    "https://api.siliconflow.com/v1", "Qwen/Qwen2.5-72B-Instruct", "硅基流动国际端点"),
            new ProviderPreset("DEEPSEEK", "DeepSeek", "CN",
                    "https://api.deepseek.com/v1", "deepseek-chat", "DeepSeek 官方兼容端点"),
            new ProviderPreset("DASHSCOPE_CN", "阿里云百炼（国内）", "CN",
                    "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus", "百炼中国大陆 OpenAI 兼容端点"),
            new ProviderPreset("DASHSCOPE_INTL", "阿里云百炼（国际）", "GLOBAL",
                    "https://dashscope-intl.aliyuncs.com/compatible-mode/v1", "qwen-plus", "百炼新加坡国际 OpenAI 兼容端点"),
            new ProviderPreset("OPENAI", "OpenAI", "GLOBAL",
                    "https://api.openai.com/v1", "gpt-4o-mini", "OpenAI 官方端点"),
            new ProviderPreset("CUSTOM", "自定义兼容网关", "CUSTOM",
                    "", "", "Ollama / vLLM / Azure / 自建 OpenAI 兼容地址")
    );

    private ProviderPresets() {
    }

    public static List<ProviderPreset> all() {
        return PRESETS;
    }

    public static ProviderPreset findByType(String providerType) {
        if (providerType == null || providerType.isBlank()) {
            return null;
        }
        String normalized = providerType.strip().toUpperCase(Locale.ROOT);
        return PRESETS.stream()
                .filter(p -> p.providerType().equals(normalized))
                .findFirst()
                .orElse(null);
    }

    public static String normalizePurpose(String purpose) {
        if (purpose == null || purpose.isBlank()) {
            return "CHAT";
        }
        String upper = purpose.strip().toUpperCase(Locale.ROOT);
        return switch (upper) {
            case "CHAT", "ASR", "TTS", "EMBEDDING" -> upper;
            default -> throw BizException.badRequest("INVALID_PROVIDER_PURPOSE", "不支持的连接用途: " + purpose);
        };
    }

    public static String normalizeBaseUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw BizException.badRequest("INVALID_BASE_URL", "端点地址不能为空");
        }
        String clean = rawUrl.strip().replaceAll("/+$", "");
        URI uri;
        try {
            uri = URI.create(clean);
        } catch (IllegalArgumentException ex) {
            throw BizException.badRequest("INVALID_BASE_URL", "端点地址格式非法");
        }
        String scheme = uri.getScheme();
        if (scheme == null || (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https"))) {
            throw BizException.badRequest("INVALID_BASE_URL", "端点地址仅支持 http 或 https 协议");
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw BizException.badRequest("INVALID_BASE_URL", "端点地址缺少有效域名或主机名");
        }
        if (uri.getUserInfo() != null) {
            throw BizException.badRequest("INVALID_BASE_URL", "端点地址中不能内嵌账号密码");
        }
        return clean;
    }

    /**
     * 兼容用户填写带或不带 /v1 后缀的兼容网关地址（如 .cn/v1、compatible-mode/v1 或根域名）。
     */
    public static String resolveOpenAiEndpoint(String baseUrl, String v1Path) {
        String clean = normalizeBaseUrl(baseUrl);
        String suffix = v1Path.startsWith("/") ? v1Path : "/" + v1Path;
        if (clean.endsWith("/v1") && suffix.startsWith("/v1/")) {
            return clean + suffix.substring(3);
        }
        if (!clean.endsWith("/v1") && !suffix.startsWith("/v1/")) {
            return clean + "/v1" + suffix;
        }
        return clean + suffix;
    }

    public static String maskApiKey(String apiKey) {
        if (apiKey == null || apiKey.isBlank()) {
            return "";
        }
        String trimmed = apiKey.strip();
        if (trimmed.length() <= 8) {
            return "****";
        }
        return trimmed.substring(0, 3) + "****" + trimmed.substring(trimmed.length() - 4);
    }

    public static String inferRegion(String providerType, String baseUrl, String requestedRegion) {
        if (requestedRegion != null && !requestedRegion.isBlank()) {
            return requestedRegion.strip().toUpperCase(Locale.ROOT);
        }
        ProviderPreset preset = findByType(providerType);
        if (preset != null && !"CUSTOM".equals(preset.providerType())) {
            return preset.region();
        }
        String lower = baseUrl == null ? "" : baseUrl.toLowerCase(Locale.ROOT);
        if (lower.contains(".cn") || lower.contains("aliyuncs.com") || lower.contains("deepseek.com")) {
            return "CN";
        }
        return "GLOBAL";
    }

    public record ProviderPreset(
            String providerType,
            String label,
            String region,
            String defaultBaseUrl,
            String defaultModel,
            String description) {
    }
}
