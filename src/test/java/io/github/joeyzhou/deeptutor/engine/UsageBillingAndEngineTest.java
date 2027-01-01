package io.github.joeyzhou.deeptutor.engine;

import com.sun.net.httpserver.HttpServer;
import io.github.joeyzhou.deeptutor.academic.AcademicService;
import io.github.joeyzhou.deeptutor.academic.AudienceType;
import io.github.joeyzhou.deeptutor.academic.AuthUser;
import io.github.joeyzhou.deeptutor.academic.ClassroomEntity;
import io.github.joeyzhou.deeptutor.academic.InstitutionEntity;
import io.github.joeyzhou.deeptutor.academic.InstitutionMapper;
import io.github.joeyzhou.deeptutor.academic.RoleType;
import io.github.joeyzhou.deeptutor.academic.UserEntity;
import io.github.joeyzhou.deeptutor.academic.UserMapper;
import io.github.joeyzhou.deeptutor.analytics.UsageBillingService;
import io.github.joeyzhou.deeptutor.common.BizException;
import io.github.joeyzhou.deeptutor.common.DeepTutorProperties;
import io.github.joeyzhou.deeptutor.common.PasswordHashUtil;
import io.github.joeyzhou.deeptutor.courseware.CoursewareService;
import io.github.joeyzhou.deeptutor.provider.ProviderConnectionService;
import io.github.joeyzhou.deeptutor.provider.ProviderPresets;
import io.github.joeyzhou.deeptutor.safety.MinorSafetyGuard;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class UsageBillingAndEngineTest {

    @Autowired
    private InstitutionMapper institutionMapper;
    @Autowired
    private UserMapper userMapper;
    @Autowired
    private AcademicService academicService;
    @Autowired
    private CoursewareService coursewareService;
    @Autowired
    private MinorSafetyGuard safetyGuard;
    @Autowired
    private UsageBillingService usageBillingService;
    @Autowired
    private TutorService tutorService;
    @Autowired
    private ProviderConnectionService providerService;

    @Test
    void verifiesBillingPrecisionUpstreamAdapterAndFullTutorLoop() throws IOException {
        // 1. 验证 BigDecimal 计费精度：1500 tokens * 0.20 cents/1k + 2.5 voice min * 3.00 cents/min = 7.8000 cents
        BigDecimal cost = usageBillingService.calculateCostCents(900, 600, new BigDecimal("2.50"));
        assertThat(cost).isEqualByComparingTo(new BigDecimal("7.8000"));

        // 2. 验证 DeepTutorEngineAdapter 多协议桥接（WS v2.0 报文、/api/system/runtime 探针与 HTTP 兜底）
        HttpServer mockUpstream = HttpServer.create(new InetSocketAddress(0), 0);
        mockUpstream.createContext("/health/ready", exchange -> {
            byte[] body = "{\"status\":\"ok\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        mockUpstream.createContext("/api/system/runtime", exchange -> {
            byte[] body = "{\"worker_id\":\"w1\",\"worker_count\":2,\"coordination_mode\":\"redis\",\"redis_status\":\"ok\",\"protocol_version\":\"2.0\"}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        mockUpstream.createContext("/api/v1/solve", exchange -> {
            byte[] body = "{\"answer\":\"先回想一下二次函数顶点式中的 h 和 k 分别代表什么？\",\"promptTokens\":120,\"completionTokens\":80,\"topic\":\"顶点式\"}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        mockUpstream.start();
        try {
            DeepTutorProperties props = new DeepTutorProperties();
            props.getUpstream().setEnabled(true);
            props.getUpstream().setUrl("http://127.0.0.1:" + mockUpstream.getAddress().getPort());
            props.getUpstream().setApiKey("test-key");
            props.getUpstream().setTimeoutSeconds(3);

            DeepTutorEngineAdapter adapter = new DeepTutorEngineAdapter(props);
            DeepTutorEngineAdapter.UpstreamStatusView status = adapter.probeUpstreamStatus();
            assertThat(status.enabled()).isTrue();
            assertThat(status.reachable()).isTrue();
            assertThat(status.upstreamProtocolVersion()).isEqualTo("2.0");
            assertThat(status.workerCount()).isEqualTo(2);
            assertThat(status.coordinationMode()).isEqualTo("redis");

            // 验证 WS v2.0 start_turn 报文严格符合上游 TurnRequest 白名单及事件流汇聚
            assertThat(DeepTutorEngineAdapter.resolveWsUri("https://tutor.example.com/").toString())
                    .isEqualTo("wss://tutor.example.com/ws");
            Map<String, Object> cmd = DeepTutorEngineAdapter.buildStartTurnPayload("inst_1_class_10_student_1", "顶点式？", List.of());
            assertThat(cmd).containsEntry("type", "start_turn")
                    .containsEntry("protocol_version", "2.0")
                    .containsEntry("capability", "chat")
                    .containsOnlyKeys("type", "protocol_version", "content", "capability", "workspace_id", "client_submission_id");

            DeepTutorEngineAdapter.TurnStreamCollector collector = new DeepTutorEngineAdapter.TurnStreamCollector(new ObjectMapper());
            collector.processEventJson("{\"type\":\"thinking\",\"content\":\"ignore\"}");
            collector.processEventJson("{\"type\":\"content\",\"content\":\"先观察\"}");
            collector.processEventJson("{\"type\":\"content\",\"content\":\"顶点坐标。\"}");
            collector.processEventJson("{\"type\":\"done\"}");
            assertThat(collector.completionFuture().join()).isEqualTo("先观察顶点坐标。");

            AuthUser dummyStudent = new AuthUser(1L, 1L, "s", "S", RoleType.STUDENT, AudienceType.AUDIENCE_ADULT);
            Optional<EngineResult> upstreamHit = adapter.trySolve(dummyStudent, 10L, "顶点式怎么配？", List.of());
            assertThat(upstreamHit).isPresent();
            assertThat(upstreamHit.get().engineMode()).isEqualTo("DEEPTUTOR_UPSTREAM");
            assertThat(upstreamHit.get().promptTokens()).isEqualTo(120L);
            assertThat(upstreamHit.get().completionTokens()).isEqualTo(80L);

            // 上游不可达时平滑返回 empty 触发本地降级
            props.getUpstream().setUrl("http://127.0.0.1:1");
            DeepTutorEngineAdapter brokenAdapter = new DeepTutorEngineAdapter(props);
            assertThat(brokenAdapter.trySolve(dummyStudent, 10L, "顶点式怎么配？", List.of())).isEmpty();
        } finally {
            mockUpstream.stop(0);
        }

        // 3. 验证全链路闭环：讲师传 PDF -> 下发班级 -> 学员提问命中精准 BBox -> 未成年学员超日配额硬拦截
        InstitutionEntity inst = createInstitution("loop-inst");
        AuthUser teacher = createUser(inst.getId(), "teacher_l", RoleType.INSTRUCTOR, AudienceType.AUDIENCE_ADULT);
        AuthUser adultStudent = createUser(inst.getId(), "adult_l", RoleType.STUDENT, AudienceType.AUDIENCE_ADULT);
        AuthUser childStudent = createUser(inst.getId(), "child_l", RoleType.STUDENT, AudienceType.AUDIENCE_CHILD);

        ClassroomEntity classroom = academicService.createClassroom(teacher, "高一数学实验班", "数学");
        academicService.joinByInviteCode(adultStudent, classroom.getInviteCode());
        academicService.joinByInviteCode(childStudent, classroom.getInviteCode());

        CoursewareService.CoursewareView cw = coursewareService.uploadPdf(
                teacher, "二次函数与抛物线", "parabola.pdf", buildTwoPagePdf(), classroom.getId());

        TutorService.TutorAskResponse adultReply = tutorService.ask(
                adultStudent, classroom.getId(), cw.id(), "How to locate parabola vertex symmetry axis?");
        assertThat(adultReply.engineMode()).isEqualTo("SPRING_AI_LOCAL_SOCRATIC");
        assertThat(adultReply.citations()).isNotEmpty();
        assertThat(adultReply.citations().getFirst().pageNo()).isEqualTo(2);
        assertThat(adultReply.citations().getFirst().normW()).isGreaterThan(0.0);
        assertThat(adultReply.citations().getFirst().normH()).isGreaterThan(0.0);
        assertThat(tutorService.listHistory(adultStudent, classroom.getId(), cw.id())).hasSize(1);
        assertThat(usageBillingService.listClassroomGaps(teacher, classroom.getId())).isNotEmpty();

        // 验证班级薄弱知识点热力雷达与家长 7 日学情周报聚合
        UsageBillingService.ClassroomRadarView radar = usageBillingService.getClassroomRadar(teacher, classroom.getId());
        assertThat(radar.totalQuestions()).isGreaterThanOrEqualTo(1);
        assertThat(radar.axes()).isNotEmpty();

        AuthUser guardian = createUser(inst.getId(), "parent_l", RoleType.GUARDIAN, AudienceType.AUDIENCE_ADULT);
        academicService.bindGuardian(teacher, guardian.userId(), childStudent.userId(), "PARENT");

        // 为未成年学员设置日配额 3 分钟（等于 1 轮问答），第 1 轮放行并命中第 1 页 BBox，第 2 轮硬拦截 429
        safetyGuard.upsertPolicy(teacher, "STUDENT", childStudent.userId(), 3, 20, "00:00", "00:00", "Asia/Shanghai", true);
        TutorService.TutorAskResponse childFirst = tutorService.ask(
                childStudent, classroom.getId(), cw.id(), "What does discriminant determine?", new BigDecimal("0.50"));
        assertThat(childFirst.citations()).isNotEmpty();
        assertThat(childFirst.citations().getFirst().pageNo()).isEqualTo(1);
        assertThat(childFirst.safetyStatus().remainingMinutes()).isZero();

        UsageBillingService.GuardianWeeklyReport report = usageBillingService.getGuardianWeeklyReport(guardian, childStudent.userId());
        assertThat(report.dailyBreakdown()).hasSize(7);
        assertThat(report.totalMinutes7d()).isGreaterThanOrEqualTo(3);
        assertThat(report.totalVoiceMinutes7d()).isEqualByComparingTo(new BigDecimal("0.50"));
        assertThat(report.weakTopics()).isNotEmpty();

        assertThatThrownBy(() -> tutorService.ask(childStudent, classroom.getId(), cw.id(), "Can I ask one more?"))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> {
                    BizException biz = (BizException) ex;
                    assertThat(biz.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(biz.getCode()).isEqualTo("MINOR_DAILY_QUOTA_EXCEEDED");
                });
    }

    @Test
    void managesReusableProviderPoolAndCompactsSessionContext() throws IOException {
        // 1. 国内/国际端点 URL 规范化与密钥脱敏
        assertThat(ProviderPresets.resolveOpenAiEndpoint("https://api.siliconflow.cn/v1/", "/v1/models"))
                .isEqualTo("https://api.siliconflow.cn/v1/models");
        assertThat(ProviderPresets.resolveOpenAiEndpoint("https://api.openai.com", "/models"))
                .isEqualTo("https://api.openai.com/v1/models");
        assertThat(ProviderPresets.maskApiKey("sk-1234567890abcdef")).isEqualTo("sk-****cdef");

        HttpServer mockProvider = HttpServer.create(new InetSocketAddress(0), 0);
        mockProvider.createContext("/v1/models", exchange -> {
            byte[] body = "{\"data\":[{\"id\":\"Qwen/Qwen2.5-72B-Instruct\"},{\"id\":\"deepseek-chat\"}]}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        mockProvider.createContext("/v1/chat/completions", exchange -> {
            byte[] body = "{\"choices\":[{\"message\":{\"content\":\"请先观察顶点式里的 h 和 k 代表什么位置？\"}}],\"usage\":{\"prompt_tokens\":45,\"completion_tokens\":22}}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        mockProvider.start();

        InstitutionEntity instA = createInstitution("prov-inst-a");
        InstitutionEntity instB = createInstitution("prov-inst-b");
        AuthUser adminA = createUser(instA.getId(), "prov_admin_a", RoleType.INSTITUTION_ADMIN, AudienceType.AUDIENCE_ADULT);
        AuthUser adminB = createUser(instB.getId(), "prov_admin_b", RoleType.INSTITUTION_ADMIN, AudienceType.AUDIENCE_ADULT);
        AuthUser studentA = createUser(instA.getId(), "prov_stu_a", RoleType.STUDENT, AudienceType.AUDIENCE_ADULT);
        ClassroomEntity classA = academicService.createClassroom(adminA, "连接池测试班", "数学");
        academicService.joinByInviteCode(studentA, classA.getInviteCode());
        CoursewareService.CoursewareView cw = coursewareService.uploadPdf(
                adminA, "抛物线基础", "para.pdf", buildTwoPagePdf(), classA.getId());

        try {
            String mockBase = "http://127.0.0.1:" + mockProvider.getAddress().getPort() + "/v1";
            ProviderConnectionService.ProviderConnectionView cn = providerService.createConnection(
                    adminA,
                    new ProviderConnectionService.CreateProviderRequest(
                            "SiliconFlow 国内测试", "SILICONFLOW_CN", "CN", mockBase,
                            "sk-cn-secret-123456", "Qwen/Qwen2.5-72B-Instruct", "CHAT", true, true, 5));
            assertThat(cn.hasApiKey()).isTrue();
            assertThat(cn.apiKeyPreview()).doesNotContain("secret");
            assertThat(cn.region()).isEqualTo("CN");
            assertThat(cn.isDefault()).isTrue();

            // 连通性校验：返回 2 个模型并记录延迟
            ProviderConnectionService.ConnectivityCheckResult check = providerService.checkConnectivity(adminA, cn.id());
            assertThat(check.status()).isEqualTo("OK");
            assertThat(check.modelCount()).isEqualTo(2);

            // 跨机构严禁操作连接池
            assertThatThrownBy(() -> providerService.checkConnectivity(adminB, cn.id()))
                    .isInstanceOf(BizException.class)
                    .extracting(ex -> ((BizException) ex).getCode())
                    .isEqualTo("CROSS_INSTITUTION_DENIED");

            // 切换同用途默认连接保证唯一默认
            ProviderConnectionService.ProviderConnectionView intl = providerService.createConnection(
                    adminA,
                    new ProviderConnectionService.CreateProviderRequest(
                            "SiliconFlow 国际", "SILICONFLOW_INTL", "GLOBAL",
                            "https://api.siliconflow.com/v1", "sk-intl-987654321",
                            "Qwen/Qwen2.5-72B-Instruct", "CHAT", false, true, 5));
            providerService.setDefault(adminA, intl.id());
            assertThat(providerService.listConnections(adminA))
                    .filteredOn(ProviderConnectionService.ProviderConnectionView::isDefault)
                    .extracting(ProviderConnectionService.ProviderConnectionView::id)
                    .containsExactly(intl.id());

            // 切回本地 mock 连接，验证问答直接复用默认 CHAT 连接
            providerService.setDefault(adminA, cn.id());
            TutorService.TutorAskResponse viaProvider = tutorService.ask(
                    studentA, classA.getId(), cw.id(), "What is the parabola vertex?");
            assertThat(viaProvider.engineMode()).isEqualTo("PROVIDER_CN");
            assertThat(viaProvider.contextBudget()).isNotNull();

            // 2. 共享上下文预算与按需会话压缩：未超保留阈值跳过；多轮长对话压缩后显著省 Token 并保留摘要与最近 N 轮
            TutorService.CompactionResultView skip = tutorService.compactSession(studentA, classA.getId(), cw.id(), 4);
            assertThat(skip.compacted()).isFalse();

            for (int i = 0; i < 6; i++) {
                tutorService.ask(studentA, classA.getId(), cw.id(),
                        "Round " + i + " please explain parabola discriminant vertex axis of symmetry step by step?");
            }
            TutorService.CompactionResultView compacted = tutorService.compactSession(studentA, classA.getId(), cw.id(), 2);
            assertThat(compacted.compacted()).isTrue();
            assertThat(compacted.compactedTurnCount()).isEqualTo(5);
            assertThat(compacted.keptRecentTurns()).isEqualTo(2);
            assertThat(compacted.tokensAfter()).isLessThan(compacted.tokensBefore());
            assertThat(compacted.tokensSaved()).isGreaterThan(0);
            assertThat(compacted.summaryText()).contains("阶段学习摘要").contains("P.");

            SessionContextBudgeter.BudgetSnapshot statusAfter = tutorService.getContextBudget(studentA, classA.getId(), cw.id());
            assertThat(statusAfter.activeTurnCount()).isEqualTo(2);
            assertThat(statusAfter.compactedTurnCount()).isEqualTo(5);
            assertThat(statusAfter.totalTokensSaved()).isEqualTo(compacted.tokensSaved());
        } finally {
            mockProvider.stop(0);
        }
    }

    private byte[] buildTwoPagePdf() throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDType1Font regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            PDPage p1 = new PDPage(PDRectangle.A4);
            doc.addPage(p1);
            try (PDPageContentStream cs = new PDPageContentStream(doc, p1)) {
                cs.beginText();
                cs.setFont(regular, 12);
                cs.newLineAtOffset(60, 700);
                cs.showText("The discriminant b^2 - 4ac determines the count of real roots.");
                cs.endText();
            }
            PDPage p2 = new PDPage(PDRectangle.A4);
            doc.addPage(p2);
            try (PDPageContentStream cs = new PDPageContentStream(doc, p2)) {
                cs.beginText();
                cs.setFont(regular, 12);
                cs.newLineAtOffset(60, 650);
                cs.showText("The parabola vertex sits at (h, k) on the vertical symmetry axis x = -b/(2a).");
                cs.endText();
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    private InstitutionEntity createInstitution(String code) {
        InstitutionEntity inst = new InstitutionEntity();
        inst.setCode(code);
        inst.setName("闭环测试机构");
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
