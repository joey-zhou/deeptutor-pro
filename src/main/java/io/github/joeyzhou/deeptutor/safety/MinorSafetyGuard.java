package io.github.joeyzhou.deeptutor.safety;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.github.joeyzhou.deeptutor.academic.AcademicAccessGuard;
import io.github.joeyzhou.deeptutor.academic.AuthUser;
import io.github.joeyzhou.deeptutor.academic.InstitutionEntity;
import io.github.joeyzhou.deeptutor.academic.InstitutionMapper;
import io.github.joeyzhou.deeptutor.analytics.StudyUsageEntity;
import io.github.joeyzhou.deeptutor.analytics.UsageBillingService;
import io.github.joeyzhou.deeptutor.common.BizException;
import io.github.joeyzhou.deeptutor.common.DeepTutorProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/**
 * 未成年人防沉迷与内容安全硬闸门：
 * 当学员标记为 AUDIENCE_CHILD 时，任何学习入口均不得绕过日时长配额、日轮次上限、夜间宵禁与内容安全检查。
 */
@Service
public class MinorSafetyGuard {

    private static final Logger log = LoggerFactory.getLogger(MinorSafetyGuard.class);
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    private final SafetyPolicyMapper policyMapper;
    private final InstitutionMapper institutionMapper;
    private final UsageBillingService usageBillingService;
    private final AcademicAccessGuard accessGuard;
    private final ContentSafetyClassifier contentSafetyClassifier;
    private final DeepTutorProperties properties;
    private final StringRedisTemplate redisTemplate;
    private final Clock clock;

    public MinorSafetyGuard(
            SafetyPolicyMapper policyMapper,
            InstitutionMapper institutionMapper,
            UsageBillingService usageBillingService,
            AcademicAccessGuard accessGuard,
            ContentSafetyClassifier contentSafetyClassifier,
            DeepTutorProperties properties,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            Clock clock) {
        this.policyMapper = policyMapper;
        this.institutionMapper = institutionMapper;
        this.usageBillingService = usageBillingService;
        this.accessGuard = accessGuard;
        this.contentSafetyClassifier = contentSafetyClassifier;
        this.properties = properties;
        this.redisTemplate = redisTemplateProvider.getIfAvailable();
        this.clock = clock;
    }

    public SafetyDecision evaluate(AuthUser actor, Long classroomId, String userText) {
        return evaluateAt(actor, classroomId, userText, clock);
    }

    /**
     * 统一按策略所在时区计算当日记账日期，避免容器 JVM 为 UTC 时在东八区 00:00-08:00 出现读写跨日错位。
     */
    public LocalDate resolveUsageDate(AuthUser actor, Long classroomId) {
        EffectivePolicy policy = resolvePolicy(actor.institutionId(), classroomId, actor.userId());
        ZoneId zone = parseZone(policy.timezone());
        return ZonedDateTime.now(clock).withZoneSameInstant(zone).toLocalDate();
    }

    public SafetyDecision evaluateAt(AuthUser actor, Long classroomId, String userText, Clock evalClock) {
        if (!actor.isChild()) {
            return new SafetyDecision(
                    true, "ADULT_EXEMPT", "成年账号不受未成年防沉迷限制",
                    0, 0, 0, 0, 0, "", false);
        }

        EffectivePolicy policy = resolvePolicy(actor.institutionId(), classroomId, actor.userId());
        ZoneId zone = parseZone(policy.timezone());
        ZonedDateTime now = ZonedDateTime.now(evalClock).withZoneSameInstant(zone);
        LocalDate today = now.toLocalDate();
        LocalTime currentTime = now.toLocalTime();
        String curfewWindow = policy.curfewStart() + "-" + policy.curfewEnd();

        UsageCounter usage = readUsageCounter(actor.institutionId(), actor.userId(), today);
        int remainingMinutes = Math.max(0, policy.dailyLimitMinutes() - usage.minutes());

        if (!policy.enabled()) {
            return new SafetyDecision(
                    true, "POLICY_PAUSED", "当前策略未启用",
                    usage.minutes(), policy.dailyLimitMinutes(), remainingMinutes,
                    usage.turns(), policy.dailyLimitTurns(), curfewWindow, false);
        }

        if (isWithinCurfew(currentTime, policy.curfewStart(), policy.curfewEnd())) {
            return new SafetyDecision(
                    false,
                    "MINOR_CURFEW_ACTIVE",
                    "现在处于未成年人夜间休息时段（" + curfewWindow + "），请按时休息，明天再继续学习吧。",
                    usage.minutes(),
                    policy.dailyLimitMinutes(),
                    remainingMinutes,
                    usage.turns(),
                    policy.dailyLimitTurns(),
                    curfewWindow,
                    true
            );
        }

        if (usage.minutes() >= policy.dailyLimitMinutes()) {
            return new SafetyDecision(
                    false,
                    "MINOR_DAILY_QUOTA_EXCEEDED",
                    "今日学习时长已达上限（" + policy.dailyLimitMinutes() + " 分钟），先休息一下眼睛，明天继续加油！",
                    usage.minutes(),
                    policy.dailyLimitMinutes(),
                    0,
                    usage.turns(),
                    policy.dailyLimitTurns(),
                    curfewWindow,
                    false
            );
        }

        if (usage.turns() >= policy.dailyLimitTurns()) {
            return new SafetyDecision(
                    false,
                    "MINOR_DAILY_TURNS_EXCEEDED",
                    "今日提问次数已达上限（" + policy.dailyLimitTurns() + " 轮），请消化整理笔记后明天再来提问。",
                    usage.minutes(),
                    policy.dailyLimitMinutes(),
                    remainingMinutes,
                    usage.turns(),
                    policy.dailyLimitTurns(),
                    curfewWindow,
                    false
            );
        }

        ContentSafetyClassifier.ClassificationResult contentCheck = contentSafetyClassifier.evaluate(userText);
        if (!contentCheck.safe()) {
            return new SafetyDecision(
                    false,
                    "MINOR_CONTENT_BLOCKED",
                    "当前问题包含不适宜未成年人的敏感内容，请专注课程教材内的知识点提问。",
                    usage.minutes(),
                    policy.dailyLimitMinutes(),
                    remainingMinutes,
                    usage.turns(),
                    policy.dailyLimitTurns(),
                    curfewWindow,
                    false
            );
        }

        return new SafetyDecision(
                true,
                "ALLOWED",
                "允许学习",
                usage.minutes(),
                policy.dailyLimitMinutes(),
                remainingMinutes,
                usage.turns(),
                policy.dailyLimitTurns(),
                curfewWindow,
                false
        );
    }

    public SafetyDecision enforceBeforeStudy(AuthUser actor, Long classroomId, String userText) {
        SafetyDecision decision = evaluate(actor, classroomId, userText);
        if (!decision.allowed()) {
            if ("MINOR_CONTENT_BLOCKED".equals(decision.reasonCode())) {
                throw new BizException(
                        HttpStatus.FORBIDDEN,
                        decision.reasonCode(),
                        decision.message(),
                        decision);
            }
            throw BizException.tooManyRequests(decision.reasonCode(), decision.message(), decision);
        }
        return decision;
    }

    public void recordRedisUsageIncrement(Long institutionId, Long studentId, LocalDate usageDate, int minutes, int turns) {
        if (!properties.getSafety().isUseRedisCounter() || redisTemplate == null) {
            return;
        }
        try {
            String minKey = redisMinutesKey(institutionId, studentId, usageDate);
            String turnKey = redisTurnsKey(institutionId, studentId, usageDate);
            redisTemplate.opsForValue().increment(minKey, Math.max(0, minutes));
            redisTemplate.expire(minKey, Duration.ofHours(48));
            redisTemplate.opsForValue().increment(turnKey, Math.max(0, turns));
            redisTemplate.expire(turnKey, Duration.ofHours(48));
        } catch (RuntimeException ex) {
            // Redis 不可用时不影响主流程；MySQL 账本始终保证未成年配额硬拦截不被绕过
            log.debug("Redis safety counter unavailable, relying on MySQL usage ledger: {}", ex.getMessage());
        }
    }

    public SafetyStatusView getStatus(AuthUser actor, Long targetStudentId, Long classroomId) {
        Long studentId = targetStudentId != null ? targetStudentId : actor.userId();
        AuthUser target = accessGuard.requireStudentDataAccess(actor, studentId);
        EffectivePolicy policy = resolvePolicy(target.institutionId(), classroomId, target.userId());
        SafetyDecision decision = evaluate(target, classroomId, null);
        return new SafetyStatusView(
                target.userId(),
                target.displayName(),
                target.audienceType().name(),
                policy.scopeType(),
                policy.dailyLimitMinutes(),
                policy.dailyLimitTurns(),
                policy.curfewStart(),
                policy.curfewEnd(),
                policy.timezone(),
                policy.enabled(),
                decision.usedMinutesToday(),
                decision.remainingMinutes(),
                decision.usedTurnsToday(),
                decision.allowed(),
                decision.reasonCode(),
                decision.message(),
                decision.inCurfew()
        );
    }

    @Transactional
    public SafetyPolicyEntity upsertPolicy(
            AuthUser actor,
            String scopeType,
            Long scopeId,
            int dailyLimitMinutes,
            int dailyLimitTurns,
            String curfewStart,
            String curfewEnd,
            String timezone,
            boolean enabled) {
        accessGuard.requireInstructorOrAdmin(actor);
        String normalizedScope = scopeType == null ? "INSTITUTION" : scopeType.trim().toUpperCase();
        long resolvedScopeId = validateScopeAndOwnership(actor, normalizedScope, scopeId);
        validateTime(curfewStart);
        validateTime(curfewEnd);
        parseZone(timezone);

        SafetyPolicyEntity existing = policyMapper.selectOne(new LambdaQueryWrapper<SafetyPolicyEntity>()
                .eq(SafetyPolicyEntity::getInstitutionId, actor.institutionId())
                .eq(SafetyPolicyEntity::getScopeType, normalizedScope)
                .eq(SafetyPolicyEntity::getScopeId, resolvedScopeId));
        if (existing == null) {
            SafetyPolicyEntity created = new SafetyPolicyEntity();
            created.setInstitutionId(actor.institutionId());
            created.setScopeType(normalizedScope);
            created.setScopeId(resolvedScopeId);
            created.setDailyLimitMinutes(dailyLimitMinutes);
            created.setDailyLimitTurns(dailyLimitTurns);
            created.setCurfewStart(curfewStart);
            created.setCurfewEnd(curfewEnd);
            created.setTimezone(timezone);
            created.setEnabled(enabled);
            created.setUpdatedAt(LocalDateTime.now(clock));
            policyMapper.insert(created);
            return created;
        }
        existing.setDailyLimitMinutes(dailyLimitMinutes);
        existing.setDailyLimitTurns(dailyLimitTurns);
        existing.setCurfewStart(curfewStart);
        existing.setCurfewEnd(curfewEnd);
        existing.setTimezone(timezone);
        existing.setEnabled(enabled);
        existing.setUpdatedAt(LocalDateTime.now(clock));
        policyMapper.updateById(existing);
        return existing;
    }

    /**
     * 精确判定宵禁窗口（左闭右开 [start, end)），支持跨午夜窗口（如 22:00-07:00）与同日窗口（如 13:00-14:00）。
     */
    static boolean isWithinCurfew(LocalTime current, String startStr, String endStr) {
        LocalTime start = LocalTime.parse(startStr, HH_MM);
        LocalTime end = LocalTime.parse(endStr, HH_MM);
        if (start.equals(end)) {
            return false;
        }
        if (start.isAfter(end)) {
            return !current.isBefore(start) || current.isBefore(end);
        }
        return !current.isBefore(start) && current.isBefore(end);
    }

    EffectivePolicy resolvePolicy(Long institutionId, Long classroomId, Long studentId) {
        SafetyPolicyEntity studentPolicy = findPolicy(institutionId, "STUDENT", studentId);
        if (studentPolicy != null) {
            return fromEntity(studentPolicy);
        }
        if (classroomId != null) {
            SafetyPolicyEntity classPolicy = findPolicy(institutionId, "CLASSROOM", classroomId);
            if (classPolicy != null) {
                return fromEntity(classPolicy);
            }
        }
        SafetyPolicyEntity instPolicy = findPolicy(institutionId, "INSTITUTION", institutionId);
        if (instPolicy != null) {
            return fromEntity(instPolicy);
        }
        InstitutionEntity inst = institutionMapper.selectById(institutionId);
        DeepTutorProperties.Safety defaults = properties.getSafety();
        return new EffectivePolicy(
                "DEFAULT",
                inst != null && inst.getDefaultChildDailyMinutes() != null
                        ? inst.getDefaultChildDailyMinutes() : defaults.getDefaultDailyMinutes(),
                defaults.getDefaultDailyTurns(),
                inst != null && inst.getDefaultCurfewStart() != null
                        ? inst.getDefaultCurfewStart() : defaults.getDefaultCurfewStart(),
                inst != null && inst.getDefaultCurfewEnd() != null
                        ? inst.getDefaultCurfewEnd() : defaults.getDefaultCurfewEnd(),
                defaults.getDefaultTimezone(),
                true
        );
    }

    private SafetyPolicyEntity findPolicy(Long institutionId, String scopeType, Long scopeId) {
        if (scopeId == null) {
            return null;
        }
        return policyMapper.selectOne(new LambdaQueryWrapper<SafetyPolicyEntity>()
                .eq(SafetyPolicyEntity::getInstitutionId, institutionId)
                .eq(SafetyPolicyEntity::getScopeType, scopeType)
                .eq(SafetyPolicyEntity::getScopeId, scopeId));
    }

    private UsageCounter readUsageCounter(Long institutionId, Long studentId, LocalDate usageDate) {
        StudyUsageEntity dbUsage = usageBillingService.getDailyUsage(institutionId, studentId, usageDate);
        int dbMinutes = dbUsage.getStudyMinutes();
        int dbTurns = dbUsage.getTurnCount();
        if (!properties.getSafety().isUseRedisCounter() || redisTemplate == null) {
            return new UsageCounter(dbMinutes, dbTurns);
        }
        try {
            String minRaw = redisTemplate.opsForValue().get(redisMinutesKey(institutionId, studentId, usageDate));
            String turnRaw = redisTemplate.opsForValue().get(redisTurnsKey(institutionId, studentId, usageDate));
            int redisMinutes = minRaw == null ? 0 : Integer.parseInt(minRaw);
            int redisTurns = turnRaw == null ? 0 : Integer.parseInt(turnRaw);
            // 取 Redis 与 MySQL 较大值，防止 Redis 重启丢键或并发延迟造成未成年配额绕过
            return new UsageCounter(Math.max(dbMinutes, redisMinutes), Math.max(dbTurns, redisTurns));
        } catch (RuntimeException ex) {
            log.debug("Redis read failed, falling back to MySQL ledger: {}", ex.getMessage());
            return new UsageCounter(dbMinutes, dbTurns);
        }
    }

    private long validateScopeAndOwnership(AuthUser actor, String scopeType, Long scopeId) {
        return switch (scopeType) {
            case "INSTITUTION" -> actor.institutionId();
            case "CLASSROOM" -> {
                if (scopeId == null) {
                    throw BizException.badRequest("SCOPE_ID_REQUIRED", "班级策略必须指定班级ID");
                }
                accessGuard.requireClassroomManageAccess(actor, scopeId);
                yield scopeId;
            }
            case "STUDENT" -> {
                if (scopeId == null) {
                    throw BizException.badRequest("SCOPE_ID_REQUIRED", "学员策略必须指定学员ID");
                }
                AuthUser student = accessGuard.loadUser(scopeId);
                accessGuard.requireInstitutionMatch(actor, student.institutionId());
                yield scopeId;
            }
            default -> throw BizException.badRequest("INVALID_SCOPE_TYPE", "策略作用域仅支持 INSTITUTION / CLASSROOM / STUDENT");
        };
    }

    private static void validateTime(String value) {
        try {
            LocalTime.parse(value, HH_MM);
        } catch (DateTimeParseException | NullPointerException ex) {
            throw BizException.badRequest("INVALID_TIME_FORMAT", "宵禁时间格式须为 HH:mm");
        }
    }

    private ZoneId parseZone(String tz) {
        try {
            return tz == null || tz.isBlank()
                    ? ZoneId.of(properties.getSafety().getDefaultTimezone())
                    : ZoneId.of(tz);
        } catch (RuntimeException ex) {
            throw BizException.badRequest("INVALID_TIMEZONE", "无效时区配置");
        }
    }

    private static EffectivePolicy fromEntity(SafetyPolicyEntity entity) {
        return new EffectivePolicy(
                entity.getScopeType(),
                entity.getDailyLimitMinutes(),
                entity.getDailyLimitTurns(),
                entity.getCurfewStart(),
                entity.getCurfewEnd(),
                entity.getTimezone(),
                Boolean.TRUE.equals(entity.getEnabled())
        );
    }

    private static String redisMinutesKey(Long instId, Long studentId, LocalDate date) {
        return "dt:safety:min:" + instId + ":" + studentId + ":" + date;
    }

    private static String redisTurnsKey(Long instId, Long studentId, LocalDate date) {
        return "dt:safety:turns:" + instId + ":" + studentId + ":" + date;
    }

    private record UsageCounter(int minutes, int turns) {
    }

    record EffectivePolicy(
            String scopeType,
            int dailyLimitMinutes,
            int dailyLimitTurns,
            String curfewStart,
            String curfewEnd,
            String timezone,
            boolean enabled) {
    }

    public record SafetyDecision(
            boolean allowed,
            String reasonCode,
            String message,
            int usedMinutesToday,
            int dailyLimitMinutes,
            int remainingMinutes,
            int usedTurnsToday,
            int dailyLimitTurns,
            String curfewWindow,
            boolean inCurfew) {
    }

    public record SafetyStatusView(
            Long studentId,
            String studentName,
            String audienceType,
            String policyScope,
            int dailyLimitMinutes,
            int dailyLimitTurns,
            String curfewStart,
            String curfewEnd,
            String timezone,
            boolean policyEnabled,
            int usedMinutesToday,
            int remainingMinutes,
            int usedTurnsToday,
            boolean allowedNow,
            String statusCode,
            String statusMessage,
            boolean inCurfew) {
    }
}
