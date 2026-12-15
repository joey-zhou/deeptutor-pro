package io.github.joeyzhou.deeptutor.miniapp;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.github.joeyzhou.deeptutor.academic.AcademicService;
import io.github.joeyzhou.deeptutor.academic.AuthService;
import io.github.joeyzhou.deeptutor.academic.AuthUser;
import io.github.joeyzhou.deeptutor.academic.ClassroomEntity;
import io.github.joeyzhou.deeptutor.academic.InstitutionEntity;
import io.github.joeyzhou.deeptutor.academic.InstitutionMapper;
import io.github.joeyzhou.deeptutor.academic.UserEntity;
import io.github.joeyzhou.deeptutor.academic.UserMapper;
import io.github.joeyzhou.deeptutor.analytics.UsageBillingService;
import io.github.joeyzhou.deeptutor.common.BizException;
import io.github.joeyzhou.deeptutor.common.DeepTutorProperties;
import io.github.joeyzhou.deeptutor.common.PasswordHashUtil;
import io.github.joeyzhou.deeptutor.engine.TutorService;
import io.github.joeyzhou.deeptutor.safety.MinorSafetyGuard;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 微信小程序服务端扩展底座：
 * 支持 wx.login code 鉴权绑定、扫码进班、移动端语音/拍照作业辅导（强制经过未成年保护闸门）及家长周报卡片推送。
 */
@Service
public class MiniAppService {

    private static final Pattern QR_CODE_PARAM = Pattern.compile("(?:[?&]code=)([A-Za-z0-9]{4,16})");

    private final InstitutionMapper institutionMapper;
    private final UserMapper userMapper;
    private final WechatBindingMapper bindingMapper;
    private final AcademicService academicService;
    private final TutorService tutorService;
    private final UsageBillingService usageBillingService;
    private final MinorSafetyGuard minorSafetyGuard;
    private final DeepTutorProperties properties;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;
    private final Clock clock;

    public MiniAppService(
            InstitutionMapper institutionMapper,
            UserMapper userMapper,
            WechatBindingMapper bindingMapper,
            AcademicService academicService,
            TutorService tutorService,
            UsageBillingService usageBillingService,
            MinorSafetyGuard minorSafetyGuard,
            DeepTutorProperties properties,
            ObjectMapper objectMapper,
            Clock clock) {
        this.institutionMapper = institutionMapper;
        this.userMapper = userMapper;
        this.bindingMapper = bindingMapper;
        this.academicService = academicService;
        this.tutorService = tutorService;
        this.usageBillingService = usageBillingService;
        this.minorSafetyGuard = minorSafetyGuard;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.clock = clock;

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(4));
        factory.setReadTimeout(Duration.ofSeconds(6));
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    @Transactional
    public MiniAppLoginResult codeLogin(
            String institutionCode,
            String wxCode,
            String bindUsername,
            String bindPassword) {
        InstitutionEntity institution = institutionMapper.selectOne(new LambdaQueryWrapper<InstitutionEntity>()
                .eq(InstitutionEntity::getCode, institutionCode.trim()));
        if (institution == null || !"ACTIVE".equals(institution.getStatus())) {
            throw BizException.unauthorized("INSTITUTION_INVALID", "机构编码无效");
        }

        WechatIdentity identity = exchangeCodeForIdentity(wxCode);
        WechatBindingEntity binding = bindingMapper.selectOne(new LambdaQueryWrapper<WechatBindingEntity>()
                .eq(WechatBindingEntity::getInstitutionId, institution.getId())
                .eq(WechatBindingEntity::getOpenId, identity.openId()));

        UserEntity user;
        if (binding != null) {
            user = userMapper.selectById(binding.getUserId());
            if (user == null || !"ACTIVE".equals(user.getStatus())) {
                throw BizException.unauthorized("ACCOUNT_UNAVAILABLE", "绑定的教务账号已停用");
            }
        } else {
            if (bindUsername == null || bindUsername.isBlank() || bindPassword == null || bindPassword.isBlank()) {
                throw BizException.unauthorized("WECHAT_BIND_REQUIRED", "首次微信登录请填写机构账号与密码完成绑定");
            }
            user = userMapper.selectOne(new LambdaQueryWrapper<UserEntity>()
                    .eq(UserEntity::getInstitutionId, institution.getId())
                    .eq(UserEntity::getUsername, bindUsername.trim()));
            if (user == null || !"ACTIVE".equals(user.getStatus())
                    || !PasswordHashUtil.matches(bindPassword, user.getPasswordHash())) {
                throw BizException.unauthorized("INVALID_CREDENTIALS", "账号或密码错误");
            }
            LocalDateTime now = LocalDateTime.now(clock);
            WechatBindingEntity created = new WechatBindingEntity();
            created.setInstitutionId(institution.getId());
            created.setUserId(user.getId());
            created.setOpenId(identity.openId());
            created.setUnionId(identity.unionId());
            created.setSubscribeWeeklyReport(true);
            created.setCreatedAt(now);
            created.setUpdatedAt(now);
            bindingMapper.insert(created);
        }

        StpUtil.login(user.getId());
        AuthService.LoginResult login = new AuthService.LoginResult(
                StpUtil.getTokenValue(), user.toAuthUser(), institution.getCode(), institution.getName());
        return new MiniAppLoginResult(login, identity.openId(), identity.sandboxMode());
    }

    public ClassroomEntity scanJoin(AuthUser actor, String qrPayload) {
        String inviteCode = extractInviteCode(qrPayload);
        return academicService.joinByInviteCode(actor, inviteCode);
    }

    public TutorService.TutorAskResponse askHomework(
            AuthUser actor,
            Long classroomId,
            Long coursewareId,
            String question,
            String photoOcrText,
            BigDecimal voiceMinutes) {
        StringBuilder merged = new StringBuilder();
        if (photoOcrText != null && !photoOcrText.isBlank()) {
            merged.append("【作业题面】").append(photoOcrText.strip()).append("\n");
        }
        merged.append(question == null ? "" : question.strip());
        // 小程序入口强制复用 TutorService 全链路，严禁绕过四层权限隔离与未成年防沉迷闸门
        return tutorService.ask(actor, classroomId, coursewareId, merged.toString(), voiceMinutes);
    }

    public GuardianMiniAppDigest getGuardianDigest(AuthUser actor, Long studentId) {
        UsageBillingService.GuardianWeeklyReport report = usageBillingService.getGuardianWeeklyReport(actor, studentId);
        MinorSafetyGuard.SafetyStatusView safety = minorSafetyGuard.getStatus(actor, studentId, null);
        return new GuardianMiniAppDigest(report, safety);
    }

    static String extractInviteCode(String qrPayload) {
        if (qrPayload == null || qrPayload.isBlank()) {
            throw BizException.badRequest("INVALID_QR_PAYLOAD", "二维码内容不能为空");
        }
        String clean = qrPayload.strip();
        Matcher m = QR_CODE_PARAM.matcher(clean);
        if (m.find()) {
            return m.group(1).toUpperCase();
        }
        return clean.toUpperCase();
    }

    private WechatIdentity exchangeCodeForIdentity(String wxCode) {
        String appId = properties.getWechat().getAppId();
        String secret = properties.getWechat().getAppSecret();
        if (appId == null || appId.isBlank() || secret == null || secret.isBlank()) {
            // 未配置真实微信 AppID/Secret 时走本地开发沙箱，保障开箱一键体验与离线单测
            return new WechatIdentity("wx_sandbox_" + wxCode.trim(), null, true);
        }
        String url = "https://api.weixin.qq.com/sns/jscode2session?appid="
                + URLEncoder.encode(appId, StandardCharsets.UTF_8)
                + "&secret=" + URLEncoder.encode(secret, StandardCharsets.UTF_8)
                + "&js_code=" + URLEncoder.encode(wxCode.trim(), StandardCharsets.UTF_8)
                + "&grant_type=authorization_code";
        String body = restClient.get().uri(url).retrieve().body(String.class);
        JsonNode json = objectMapper.readTree(body == null ? "{}" : body);
        String openId = json.path("openid").asString("");
        if (openId.isBlank()) {
            throw BizException.unauthorized("WECHAT_CODE_INVALID", "微信登录凭证无效或已过期");
        }
        String unionId = json.path("unionid").asString("");
        return new WechatIdentity(openId, unionId.isBlank() ? null : unionId, false);
    }

    private record WechatIdentity(String openId, String unionId, boolean sandboxMode) {
    }

    public record MiniAppLoginResult(
            AuthService.LoginResult session,
            String openId,
            boolean sandboxMode) {
    }

    public record GuardianMiniAppDigest(
            UsageBillingService.GuardianWeeklyReport weeklyReport,
            MinorSafetyGuard.SafetyStatusView safetyStatus) {
    }
}
