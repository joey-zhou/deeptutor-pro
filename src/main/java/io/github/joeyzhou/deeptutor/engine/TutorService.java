package io.github.joeyzhou.deeptutor.engine;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.github.joeyzhou.deeptutor.academic.AcademicAccessGuard;
import io.github.joeyzhou.deeptutor.academic.AuthUser;
import io.github.joeyzhou.deeptutor.analytics.ErrorDiagnosisService;
import io.github.joeyzhou.deeptutor.analytics.UsageBillingService;
import io.github.joeyzhou.deeptutor.common.DeepTutorProperties;
import io.github.joeyzhou.deeptutor.courseware.CoursewareCitationRetriever;
import io.github.joeyzhou.deeptutor.courseware.CoursewareEntity;
import io.github.joeyzhou.deeptutor.courseware.CoursewarePageBoxEntity;
import io.github.joeyzhou.deeptutor.courseware.CoursewareService;
import io.github.joeyzhou.deeptutor.provider.ProviderConnectionService;
import io.github.joeyzhou.deeptutor.safety.MinorSafetyGuard;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 教学问答全链路编排服务：
 * 教务权限隔离 -> 未成年防沉迷硬拦截 -> PDFBox 坐标检索 -> 上游 DeepTutor / Spring AI 苏格拉底引擎 -> 用量计费与薄弱点落库。
 */
@Service
public class TutorService {

    private final AcademicAccessGuard accessGuard;
    private final CoursewareService coursewareService;
    private final CoursewareCitationRetriever citationRetriever;
    private final MinorSafetyGuard minorSafetyGuard;
    private final DeepTutorEngineAdapter deepTutorEngineAdapter;
    private final SpringAiSocraticEngine socraticEngine;
    private final UsageBillingService usageBillingService;
    private final ErrorDiagnosisService errorDiagnosisService;
    private final TutorTurnMapper tutorTurnMapper;
    private final SessionCompactionMapper compactionMapper;
    private final ProviderConnectionService providerConnectionService;
    private final DeepTutorProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public TutorService(
            AcademicAccessGuard accessGuard,
            CoursewareService coursewareService,
            CoursewareCitationRetriever citationRetriever,
            MinorSafetyGuard minorSafetyGuard,
            DeepTutorEngineAdapter deepTutorEngineAdapter,
            SpringAiSocraticEngine socraticEngine,
            UsageBillingService usageBillingService,
            ErrorDiagnosisService errorDiagnosisService,
            TutorTurnMapper tutorTurnMapper,
            SessionCompactionMapper compactionMapper,
            ProviderConnectionService providerConnectionService,
            DeepTutorProperties properties,
            ObjectMapper objectMapper,
            Clock clock) {
        this.accessGuard = accessGuard;
        this.coursewareService = coursewareService;
        this.citationRetriever = citationRetriever;
        this.minorSafetyGuard = minorSafetyGuard;
        this.deepTutorEngineAdapter = deepTutorEngineAdapter;
        this.socraticEngine = socraticEngine;
        this.usageBillingService = usageBillingService;
        this.errorDiagnosisService = errorDiagnosisService;
        this.tutorTurnMapper = tutorTurnMapper;
        this.compactionMapper = compactionMapper;
        this.providerConnectionService = providerConnectionService;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    public TutorAskResponse ask(AuthUser actor, Long classroomId, Long coursewareId, String question) {
        return ask(actor, classroomId, coursewareId, question, BigDecimal.ZERO);
    }

    public TutorAskResponse ask(
            AuthUser actor,
            Long classroomId,
            Long coursewareId,
            String question,
            BigDecimal voiceMinutes) {
        accessGuard.requireClassroomAccess(actor, classroomId);
        // 未成年保护硬闸门：任何问答在触达推理引擎前必须通过日配额、宵禁与安全审查
        minorSafetyGuard.enforceBeforeStudy(actor, classroomId, question);

        List<TutorTurnEntity> priorTurns = querySessionTurnsAsc(actor, classroomId, coursewareId);
        SessionCompactionEntity latestCompaction = findLatestCompaction(actor, classroomId, coursewareId);
        List<TutorTurnEntity> activeTurns = SessionContextBudgeter.filterActiveTurns(priorTurns, latestCompaction);
        String conversationContext = SessionContextBudgeter.composeConversationContext(
                latestCompaction == null ? "" : latestCompaction.getSummaryText(), activeTurns);
        Optional<ProviderConnectionService.ResolvedProviderConfig> providerOverride =
                providerConnectionService.resolveDefault(actor.institutionId(), "CHAT");

        List<TutorCitation> citations = resolveAuthorizedCitations(actor, classroomId, coursewareId, question);
        EngineResult result = deepTutorEngineAdapter.trySolve(actor, classroomId, question, citations)
                .orElseGet(() -> socraticEngine.tutor(
                        question, citations, conversationContext, providerOverride.orElse(null)));

        int addedMinutes = Math.max(1, properties.getSafety().getMinutesPerTurn());
        BigDecimal safeVoice = voiceMinutes == null ? BigDecimal.ZERO : voiceMinutes.max(BigDecimal.ZERO);
        LocalDate today = minorSafetyGuard.resolveUsageDate(actor, classroomId);
        usageBillingService.recordUsage(
                actor.institutionId(),
                classroomId,
                actor.userId(),
                today,
                addedMinutes,
                1,
                result.promptTokens(),
                result.completionTokens(),
                safeVoice
        );
        minorSafetyGuard.recordRedisUsageIncrement(actor.institutionId(), actor.userId(), today, addedMinutes, 1);

        Long citedCoursewareId = coursewareId != null ? coursewareId
                : (citations.isEmpty() ? null : citations.getFirst().coursewareId());
        usageBillingService.recordKnowledgeGap(actor.institutionId(), classroomId, citedCoursewareId, result.detectedTopic());

        BigDecimal turnCost = usageBillingService.calculateCostCents(
                result.promptTokens(), result.completionTokens(), safeVoice);

        TutorTurnEntity turn = new TutorTurnEntity();
        turn.setInstitutionId(actor.institutionId());
        turn.setClassroomId(classroomId);
        turn.setStudentId(actor.userId());
        turn.setCoursewareId(citedCoursewareId);
        turn.setQuestion(question);
        turn.setAnswer(result.answer());
        turn.setCitationsJson(writeCitationsJson(result.citations()));
        turn.setEngineMode(result.engineMode());
        turn.setTokensUsed((int) (result.promptTokens() + result.completionTokens()));
        turn.setCreatedAt(LocalDateTime.now(clock));
        tutorTurnMapper.insert(turn);
        errorDiagnosisService.diagnoseAndRecord(
                actor.institutionId(), classroomId, actor.userId(), turn.getId(), result.detectedTopic(), question);

        MinorSafetyGuard.SafetyDecision afterSafety = minorSafetyGuard.evaluate(actor, classroomId, null);
        SessionContextBudgeter.BudgetSnapshot contextBudget = getContextBudget(actor, classroomId, coursewareId);
        return new TutorAskResponse(
                turn.getId(),
                classroomId,
                citedCoursewareId,
                question,
                result.answer(),
                result.engineMode(),
                result.detectedTopic(),
                result.citations(),
                result.promptTokens() + result.completionTokens(),
                turnCost,
                afterSafety,
                contextBudget
        );
    }

    public SessionContextBudgeter.BudgetSnapshot getContextBudget(
            AuthUser actor, Long classroomId, Long coursewareId) {
        accessGuard.requireClassroomAccess(actor, classroomId);
        List<TutorTurnEntity> turns = querySessionTurnsAsc(actor, classroomId, coursewareId);
        List<SessionCompactionEntity> compactions = querySessionCompactionsDesc(actor, classroomId, coursewareId);
        SessionCompactionEntity latest = compactions.isEmpty() ? null : compactions.getFirst();
        int totalSaved = compactions.stream()
                .mapToInt(c -> c.getTokensSaved() == null ? 0 : c.getTokensSaved())
                .sum();
        DeepTutorProperties.Context ctx = properties.getContext();
        return SessionContextBudgeter.measureBudget(
                turns,
                latest,
                totalSaved,
                ctx.getMaxContextTokens(),
                ctx.getSystemPromptReserveTokens(),
                ctx.getKeepRecentTurns(),
                ctx.getCompactSuggestRatio()
        );
    }

    /**
     * 按需压缩当前学员会话：保留系统指令预算与最近 N 轮完整对话，将更早轮次写入结构化学习摘要。
     */
    @Transactional
    public CompactionResultView compactSession(
            AuthUser actor, Long classroomId, Long coursewareId, Integer requestedKeepRecent) {
        accessGuard.requireClassroomAccess(actor, classroomId);
        DeepTutorProperties.Context ctx = properties.getContext();
        int keepRecent = requestedKeepRecent == null
                ? ctx.getKeepRecentTurns()
                : Math.max(1, Math.min(20, requestedKeepRecent));

        List<TutorTurnEntity> turns = querySessionTurnsAsc(actor, classroomId, coursewareId);
        List<SessionCompactionEntity> compactions = querySessionCompactionsDesc(actor, classroomId, coursewareId);
        SessionCompactionEntity latest = compactions.isEmpty() ? null : compactions.getFirst();

        SessionContextBudgeter.CompactionPlan plan = SessionContextBudgeter.planCompaction(
                turns, latest, ctx.getSystemPromptReserveTokens(), keepRecent);
        if (!plan.shouldApply()) {
            SessionContextBudgeter.BudgetSnapshot current = getContextBudget(actor, classroomId, coursewareId);
            return new CompactionResultView(
                    false,
                    null,
                    0,
                    keepRecent,
                    plan.tokensBefore(),
                    plan.tokensAfter(),
                    0,
                    current.latestSummary(),
                    current
            );
        }

        SessionCompactionEntity record = new SessionCompactionEntity();
        record.setInstitutionId(actor.institutionId());
        record.setClassroomId(classroomId);
        record.setStudentId(actor.userId());
        record.setCoursewareId(coursewareId);
        record.setCompactedThroughTurnId(plan.compactedThroughTurnId());
        record.setCompactedTurnCount(plan.compactedTurnCount());
        record.setKeptRecentTurns(plan.keptRecentTurns());
        record.setSummaryText(plan.summaryText());
        record.setTokensBefore(plan.tokensBefore());
        record.setTokensAfter(plan.tokensAfter());
        record.setTokensSaved(plan.tokensSaved());
        record.setCreatedAt(LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS));
        compactionMapper.insert(record);

        SessionContextBudgeter.BudgetSnapshot updated = getContextBudget(actor, classroomId, coursewareId);
        return new CompactionResultView(
                true,
                record.getId(),
                record.getCompactedTurnCount(),
                record.getKeptRecentTurns(),
                record.getTokensBefore(),
                record.getTokensAfter(),
                record.getTokensSaved(),
                record.getSummaryText(),
                updated
        );
    }

    public SseEmitter askStream(AuthUser actor, Long classroomId, Long coursewareId, String question) {
        // 先在请求线程完成鉴权与未成年安全硬拦截，被拦截时直接返回 403/429 JSON
        accessGuard.requireClassroomAccess(actor, classroomId);
        minorSafetyGuard.enforceBeforeStudy(actor, classroomId, question);

        SseEmitter emitter = new SseEmitter(60_000L);
        Thread.startVirtualThread(() -> {
            try {
                TutorAskResponse response = ask(actor, classroomId, coursewareId, question);
                emitter.send(SseEmitter.event().name("citation").data(response.citations()));
                String answer = response.answer();
                int chunkSize = 18;
                for (int i = 0; i < answer.length(); i += chunkSize) {
                    String chunk = answer.substring(i, Math.min(answer.length(), i + chunkSize));
                    emitter.send(SseEmitter.event().name("token").data(Map.of("text", chunk)));
                }
                emitter.send(SseEmitter.event().name("done").data(response));
                emitter.complete();
            } catch (IOException | RuntimeException ex) {
                emitter.completeWithError(ex);
            }
        });
        return emitter;
    }

    private List<TutorTurnEntity> querySessionTurnsAsc(AuthUser actor, Long classroomId, Long coursewareId) {
        LambdaQueryWrapper<TutorTurnEntity> wrapper = new LambdaQueryWrapper<TutorTurnEntity>()
                .eq(TutorTurnEntity::getInstitutionId, actor.institutionId())
                .eq(TutorTurnEntity::getClassroomId, classroomId)
                .eq(TutorTurnEntity::getStudentId, actor.userId())
                .orderByAsc(TutorTurnEntity::getId);
        if (coursewareId != null) {
            wrapper.eq(TutorTurnEntity::getCoursewareId, coursewareId);
        }
        return tutorTurnMapper.selectList(wrapper);
    }

    private List<SessionCompactionEntity> querySessionCompactionsDesc(
            AuthUser actor, Long classroomId, Long coursewareId) {
        LambdaQueryWrapper<SessionCompactionEntity> wrapper = new LambdaQueryWrapper<SessionCompactionEntity>()
                .eq(SessionCompactionEntity::getInstitutionId, actor.institutionId())
                .eq(SessionCompactionEntity::getClassroomId, classroomId)
                .eq(SessionCompactionEntity::getStudentId, actor.userId())
                .orderByDesc(SessionCompactionEntity::getId);
        if (coursewareId != null) {
            wrapper.eq(SessionCompactionEntity::getCoursewareId, coursewareId);
        } else {
            wrapper.isNull(SessionCompactionEntity::getCoursewareId);
        }
        return compactionMapper.selectList(wrapper);
    }

    private SessionCompactionEntity findLatestCompaction(AuthUser actor, Long classroomId, Long coursewareId) {
        List<SessionCompactionEntity> list = querySessionCompactionsDesc(actor, classroomId, coursewareId);
        return list.isEmpty() ? null : list.getFirst();
    }

    public List<TutorTurnView> listHistory(AuthUser actor, Long classroomId, Long coursewareId) {
        accessGuard.requireClassroomAccess(actor, classroomId);
        return querySessionTurnsAsc(actor, classroomId, coursewareId).stream()
                .map(t -> new TutorTurnView(
                        t.getId(),
                        t.getClassroomId(),
                        t.getCoursewareId(),
                        t.getQuestion(),
                        t.getAnswer(),
                        t.getEngineMode(),
                        t.getTokensUsed(),
                        readCitationsJson(t.getCitationsJson()),
                        t.getCreatedAt() == null ? "" : t.getCreatedAt().toString()
                ))
                .toList();
    }

    private List<TutorCitation> resolveAuthorizedCitations(
            AuthUser actor,
            Long classroomId,
            Long coursewareId,
            String question) {
        Map<Long, String> titleMap = new HashMap<>();
        List<CoursewarePageBoxEntity> allBoxes = new ArrayList<>();
        if (coursewareId != null) {
            CoursewareEntity cw = coursewareService.requireCoursewareReadAccess(actor, coursewareId, classroomId);
            titleMap.put(cw.getId(), cw.getTitle());
            allBoxes.addAll(coursewareService.listPageBoxes(actor, coursewareId, classroomId, null));
        } else {
            List<CoursewareService.CoursewareView> classCourseware = coursewareService.listClassroomCourseware(actor, classroomId);
            for (CoursewareService.CoursewareView cw : classCourseware) {
                titleMap.put(cw.id(), cw.title());
                allBoxes.addAll(coursewareService.listPageBoxes(actor, cw.id(), classroomId, null));
            }
        }
        if (allBoxes.isEmpty()) {
            return List.of();
        }
        return citationRetriever.retrieveTopK(question, allBoxes, 3).stream()
                .map(hit -> TutorCitation.fromBox(
                        hit.box(),
                        titleMap.getOrDefault(hit.box().getCoursewareId(), "课程教材"),
                        hit.score()))
                .toList();
    }

    private String writeCitationsJson(List<TutorCitation> citations) {
        return objectMapper.writeValueAsString(citations);
    }

    private List<TutorCitation> readCitationsJson(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        return objectMapper.readValue(json, new TypeReference<>() {
        });
    }

    public record TutorAskResponse(
            Long turnId,
            Long classroomId,
            Long coursewareId,
            String question,
            String answer,
            String engineMode,
            String detectedTopic,
            List<TutorCitation> citations,
            long tokensUsed,
            BigDecimal costCents,
            MinorSafetyGuard.SafetyDecision safetyStatus,
            SessionContextBudgeter.BudgetSnapshot contextBudget) {
    }

    public record CompactionResultView(
            boolean compacted,
            Long compactionId,
            int compactedTurnCount,
            int keptRecentTurns,
            int tokensBefore,
            int tokensAfter,
            int tokensSaved,
            String summaryText,
            SessionContextBudgeter.BudgetSnapshot budgetStatus) {
    }

    public record TutorTurnView(
            Long turnId,
            Long classroomId,
            Long coursewareId,
            String question,
            String answer,
            String engineMode,
            Integer tokensUsed,
            List<TutorCitation> citations,
            String createdAt) {
    }
}
