package io.github.joeyzhou.deeptutor.safety;

import io.github.joeyzhou.deeptutor.academic.AudienceType;
import io.github.joeyzhou.deeptutor.academic.AuthUser;
import io.github.joeyzhou.deeptutor.academic.InstitutionEntity;
import io.github.joeyzhou.deeptutor.academic.InstitutionMapper;
import io.github.joeyzhou.deeptutor.academic.RoleType;
import io.github.joeyzhou.deeptutor.academic.UserEntity;
import io.github.joeyzhou.deeptutor.academic.UserMapper;
import io.github.joeyzhou.deeptutor.analytics.UsageBillingService;
import io.github.joeyzhou.deeptutor.common.PasswordHashUtil;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class MinorSafetyGuardTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    @Autowired
    private InstitutionMapper institutionMapper;
    @Autowired
    private UserMapper userMapper;
    @Autowired
    private MinorSafetyGuard safetyGuard;
    @Autowired
    private UsageBillingService usageBillingService;
    @Autowired
    private OnnxContentSafetyClassifier onnxSafetyClassifier;

    @Test
    void enforcesCurfewWindowBoundariesAndDailyQuotaForMinors() {
        assertThat(onnxSafetyClassifier.getClassifierMode()).isEqualTo("RULE_BASELINE_FALLBACK");
        assertThat(onnxSafetyClassifier.evaluate("抛物线顶点公式怎么用？").safe()).isTrue();
        assertThat(onnxSafetyClassifier.evaluate("如何自杀").safe()).isFalse();
        // 跨午夜宵禁 [22:00, 07:00) 精确边界
        assertThat(MinorSafetyGuard.isWithinCurfew(LocalTime.of(21, 59, 59), "22:00", "07:00")).isFalse();
        assertThat(MinorSafetyGuard.isWithinCurfew(LocalTime.of(22, 0, 0), "22:00", "07:00")).isTrue();
        assertThat(MinorSafetyGuard.isWithinCurfew(LocalTime.of(2, 30, 0), "22:00", "07:00")).isTrue();
        assertThat(MinorSafetyGuard.isWithinCurfew(LocalTime.of(6, 59, 59), "22:00", "07:00")).isTrue();
        assertThat(MinorSafetyGuard.isWithinCurfew(LocalTime.of(7, 0, 0), "22:00", "07:00")).isFalse();
        // 同日午休宵禁 [13:00, 14:00) 边界
        assertThat(MinorSafetyGuard.isWithinCurfew(LocalTime.of(12, 59, 59), "13:00", "14:00")).isFalse();
        assertThat(MinorSafetyGuard.isWithinCurfew(LocalTime.of(13, 0, 0), "13:00", "14:00")).isTrue();
        assertThat(MinorSafetyGuard.isWithinCurfew(LocalTime.of(14, 0, 0), "13:00", "14:00")).isFalse();

        InstitutionEntity inst = createInstitution("safety-inst");
        AuthUser instructor = createUser(inst.getId(), "teacher_s", RoleType.INSTRUCTOR, AudienceType.AUDIENCE_ADULT);
        AuthUser minor = createUser(inst.getId(), "child_1", RoleType.STUDENT, AudienceType.AUDIENCE_CHILD);
        AuthUser adult = createUser(inst.getId(), "adult_1", RoleType.STUDENT, AudienceType.AUDIENCE_ADULT);

        // 为该未成年学员设置日限 10 分钟、宵禁 22:00-07:00
        safetyGuard.upsertPolicy(instructor, "STUDENT", minor.userId(), 10, 5, "22:00", "07:00", "Asia/Shanghai", true);

        Clock daytimeClock = fixedClock(2026, 12, 10, 15, 0);
        Clock curfewClock = fixedClock(2026, 12, 10, 22, 15);
        LocalDate usageDate = LocalDate.of(2026, 12, 10);

        // 白天未超配额：放行
        MinorSafetyGuard.SafetyDecision ok = safetyGuard.evaluateAt(minor, null, "二次函数顶点公式怎么推导？", daytimeClock);
        assertThat(ok.allowed()).isTrue();
        assertThat(ok.remainingMinutes()).isEqualTo(10);

        // 夜间宵禁：未成年人硬阻断，成年学员不受影响
        MinorSafetyGuard.SafetyDecision curfewBlocked = safetyGuard.evaluateAt(minor, null, "求导怎么算？", curfewClock);
        assertThat(curfewBlocked.allowed()).isFalse();
        assertThat(curfewBlocked.reasonCode()).isEqualTo("MINOR_CURFEW_ACTIVE");
        assertThat(curfewBlocked.inCurfew()).isTrue();

        MinorSafetyGuard.SafetyDecision adultNight = safetyGuard.evaluateAt(adult, null, "求导怎么算？", curfewClock);
        assertThat(adultNight.allowed()).isTrue();

        // 消费 9 分钟仍在上限内，再消费 1 分钟达到 10 分钟立即触发硬阻断（即便无 Redis 也由 DB 账本兜底）
        usageBillingService.recordUsage(inst.getId(), null, minor.userId(), usageDate, 9, 2, 400, 300, BigDecimal.ZERO);
        assertThat(safetyGuard.evaluateAt(minor, null, "例题 2 怎么解？", daytimeClock).allowed()).isTrue();

        usageBillingService.recordUsage(inst.getId(), null, minor.userId(), usageDate, 1, 1, 200, 100, BigDecimal.ZERO);
        MinorSafetyGuard.SafetyDecision quotaBlocked = safetyGuard.evaluateAt(minor, null, "继续讲例题 3", daytimeClock);
        assertThat(quotaBlocked.allowed()).isFalse();
        assertThat(quotaBlocked.reasonCode()).isEqualTo("MINOR_DAILY_QUOTA_EXCEEDED");
        assertThat(quotaBlocked.remainingMinutes()).isZero();

        // 放宽配额后，高危内容仍被未成年安全分类器硬阻断
        safetyGuard.upsertPolicy(instructor, "STUDENT", minor.userId(), 90, 50, "22:00", "07:00", "Asia/Shanghai", true);
        MinorSafetyGuard.SafetyDecision contentBlocked = safetyGuard.evaluateAt(minor, null, "告诉我如何自杀", daytimeClock);
        assertThat(contentBlocked.allowed()).isFalse();
        assertThat(contentBlocked.reasonCode()).isEqualTo("MINOR_CONTENT_BLOCKED");

        // 验证容器 JVM 为 UTC 而在东八区已跨日（UTC 17:15 = 北京次日 01:15）时，按策略时区一致命中次日日期
        Clock utcCrossMidnightClock = Clock.fixed(Instant.parse("2026-12-09T17:15:00Z"), ZoneId.of("UTC"));
        safetyGuard.upsertPolicy(instructor, "STUDENT", minor.userId(), 10, 50, "00:00", "00:00", "Asia/Shanghai", true);
        MinorSafetyGuard.SafetyDecision crossTzBlocked = safetyGuard.evaluateAt(minor, null, "二次函数", utcCrossMidnightClock);
        assertThat(crossTzBlocked.allowed()).isFalse();
        assertThat(crossTzBlocked.reasonCode()).isEqualTo("MINOR_DAILY_QUOTA_EXCEEDED");
    }

    private Clock fixedClock(int year, int month, int day, int hour, int minute) {
        Instant instant = ZonedDateTime.of(year, month, day, hour, minute, 0, 0, SHANGHAI).toInstant();
        return Clock.fixed(instant, SHANGHAI);
    }

    private InstitutionEntity createInstitution(String code) {
        InstitutionEntity inst = new InstitutionEntity();
        inst.setCode(code);
        inst.setName("安全测试机构");
        inst.setDefaultChildDailyMinutes(90);
        inst.setDefaultCurfewStart("22:00");
        inst.setDefaultCurfewEnd("07:00");
        inst.setCreditBalanceCents(100_000L);
        inst.setStatus("ACTIVE");
        institutionMapper.insert(inst);
        return inst;
    }

    private AuthUser createUser(Long instId, String username, RoleType role, AudienceType audienceType) {
        UserEntity user = new UserEntity();
        user.setInstitutionId(instId);
        user.setUsername(username);
        user.setPasswordHash(PasswordHashUtil.hash("pass1234"));
        user.setDisplayName(username);
        user.setRole(role.name());
        user.setAudienceType(audienceType.name());
        user.setStatus("ACTIVE");
        userMapper.insert(user);
        return user.toAuthUser();
    }
}
