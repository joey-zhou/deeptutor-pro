package io.github.joeyzhou.deeptutor.miniapp;

import io.github.joeyzhou.deeptutor.academic.AcademicService;
import io.github.joeyzhou.deeptutor.academic.AudienceType;
import io.github.joeyzhou.deeptutor.academic.AuthUser;
import io.github.joeyzhou.deeptutor.academic.ClassroomEntity;
import io.github.joeyzhou.deeptutor.academic.InstitutionEntity;
import io.github.joeyzhou.deeptutor.academic.InstitutionMapper;
import io.github.joeyzhou.deeptutor.academic.RoleType;
import io.github.joeyzhou.deeptutor.academic.UserEntity;
import io.github.joeyzhou.deeptutor.academic.UserMapper;
import io.github.joeyzhou.deeptutor.analytics.ErrorDiagnosisService;
import io.github.joeyzhou.deeptutor.billing.OrderBillingService;
import io.github.joeyzhou.deeptutor.billing.QuotaPackageEntity;
import io.github.joeyzhou.deeptutor.common.BizException;
import io.github.joeyzhou.deeptutor.common.PasswordHashUtil;
import io.github.joeyzhou.deeptutor.safety.MinorSafetyGuard;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class CommercialMiniAppTest {

    @Autowired
    private InstitutionMapper institutionMapper;
    @Autowired
    private UserMapper userMapper;
    @Autowired
    private AcademicService academicService;
    @Autowired
    private MinorSafetyGuard safetyGuard;
    @Autowired
    private OrderBillingService orderBillingService;
    @Autowired
    private MiniAppService miniAppService;
    @Autowired
    private ErrorDiagnosisService errorDiagnosisService;

    @Test
    void enforcesIdempotentWechatPayCallbackMiniAppSafetyAndErrorDiagnosis() {
        InstitutionEntity instA = createInstitution("wx-inst-a", 10_000L);
        InstitutionEntity instB = createInstitution("wx-inst-b", 10_000L);

        AuthUser teacherA = createUser(instA.getId(), "teacher_wx", RoleType.INSTRUCTOR, AudienceType.AUDIENCE_ADULT);
        AuthUser childA = createUser(instA.getId(), "child_wx", RoleType.STUDENT, AudienceType.AUDIENCE_CHILD);
        AuthUser studentB = createUser(instB.getId(), "student_b", RoleType.STUDENT, AudienceType.AUDIENCE_ADULT);

        ClassroomEntity classA = academicService.createClassroom(teacherA, "小程序冲刺班", "数学");

        // 1. 微信扫码二维码深链入班：同机构放行，跨机构拦截
        ClassroomEntity joined = miniAppService.scanJoin(
                childA, "https://deeptutor.example/join?code=" + classA.getInviteCode());
        assertThat(joined.getId()).isEqualTo(classA.getId());
        assertThatThrownBy(() -> miniAppService.scanJoin(studentB, "deeptutor://join?code=" + classA.getInviteCode()))
                .isInstanceOf(BizException.class)
                .extracting(ex -> ((BizException) ex).getCode())
                .isEqualTo("CROSS_INSTITUTION_DENIED");

        // 2. 小程序作业提问强制过未成年防沉迷闸门 + 自动写入错因归类
        safetyGuard.upsertPolicy(teacherA, "STUDENT", childA.userId(), 3, 10, "00:00", "00:00", "Asia/Shanghai", true);
        miniAppService.askHomework(childA, classA.getId(), null, "第二步移项时为什么负号算错了？", "x^2 - 5x + 6 = 0", new BigDecimal("0.40"));

        ErrorDiagnosisService.ClassroomDiagnosisSummary diag =
                errorDiagnosisService.getClassroomSummary(teacherA, classA.getId());
        assertThat(diag.totalSamples()).isEqualTo(1);
        assertThat(diag.distribution().getFirst().category()).isEqualTo("CALCULATION_SLIP");

        // 未成年学员达到日配额上限后，小程序入口同样硬阻断 HTTP 429，绝不允许绕过
        assertThatThrownBy(() -> miniAppService.askHomework(
                childA, classA.getId(), null, "再问一道题", null, BigDecimal.ZERO))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> {
                    BizException biz = (BizException) ex;
                    assertThat(biz.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(biz.getCode()).isEqualTo("MINOR_DAILY_QUOTA_EXCEEDED");
                });

        // 3. 课时包订单创建、跨机构拦截、微信支付回调验签与幂等防重放
        List<QuotaPackageEntity> packages = orderBillingService.listPackages(childA);
        assertThat(packages).hasSize(3);
        QuotaPackageEntity monthPkg = packages.get(1);

        assertThatThrownBy(() -> orderBillingService.createOrder(studentB, monthPkg.getId(), "WECHAT_PAY"))
                .isInstanceOf(BizException.class)
                .extracting(ex -> ((BizException) ex).getCode())
                .isEqualTo("CROSS_INSTITUTION_DENIED");

        OrderBillingService.OrderCreateResult order = orderBillingService.createOrder(childA, monthPkg.getId(), "WECHAT_PAY");
        assertThat(order.status()).isEqualTo("PENDING");

        // 伪造签名必须拒绝
        assertThatThrownBy(() -> orderBillingService.handleWechatPayNotify(
                order.outTradeNo(), "wx_tx_001", order.amountCents(), "forged-sig"))
                .isInstanceOf(BizException.class)
                .extracting(ex -> ((BizException) ex).getCode())
                .isEqualTo("INVALID_PAY_SIGNATURE");

        long balanceBefore = institutionMapper.selectById(instA.getId()).getCreditBalanceCents();
        String validSig = orderBillingService.signNotifyPayload(order.outTradeNo(), "wx_tx_001", order.amountCents());

        // 首次回调成功入账
        OrderBillingService.PayNotifyResult first = orderBillingService.handleWechatPayNotify(
                order.outTradeNo(), "wx_tx_001", order.amountCents(), validSig);
        assertThat(first.alreadyProcessed()).isFalse();
        assertThat(first.institutionBalanceCents()).isEqualTo(balanceBefore + order.creditGrantCents());

        // 重复重放同一回调：幂等返回 alreadyProcessed=true 且余额绝不重复叠加
        OrderBillingService.PayNotifyResult replay = orderBillingService.handleWechatPayNotify(
                order.outTradeNo(), "wx_tx_001", order.amountCents(), validSig);
        assertThat(replay.alreadyProcessed()).isTrue();
        assertThat(replay.institutionBalanceCents()).isEqualTo(balanceBefore + order.creditGrantCents());
    }

    private InstitutionEntity createInstitution(String code, long balanceCents) {
        InstitutionEntity inst = new InstitutionEntity();
        inst.setCode(code);
        inst.setName("机构-" + code);
        inst.setDefaultChildDailyMinutes(90);
        inst.setDefaultCurfewStart("22:00");
        inst.setDefaultCurfewEnd("07:00");
        inst.setCreditBalanceCents(balanceCents);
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
