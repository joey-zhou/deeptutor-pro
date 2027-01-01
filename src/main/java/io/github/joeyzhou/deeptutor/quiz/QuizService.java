package io.github.joeyzhou.deeptutor.quiz;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.github.joeyzhou.deeptutor.academic.AcademicAccessGuard;
import io.github.joeyzhou.deeptutor.academic.AuthUser;
import io.github.joeyzhou.deeptutor.academic.RoleType;
import io.github.joeyzhou.deeptutor.analytics.ErrorDiagnosisService;
import io.github.joeyzhou.deeptutor.analytics.UsageBillingService;
import io.github.joeyzhou.deeptutor.common.BizException;
import io.github.joeyzhou.deeptutor.courseware.CoursewareEntity;
import io.github.joeyzhou.deeptutor.courseware.CoursewareMapper;
import io.github.joeyzhou.deeptutor.courseware.CoursewarePageBoxEntity;
import io.github.joeyzhou.deeptutor.courseware.CoursewarePageBoxMapper;
import io.github.joeyzhou.deeptutor.courseware.CoursewareService;
import io.github.joeyzhou.deeptutor.engine.TutorCitation;
import io.github.joeyzhou.deeptutor.safety.MinorSafetyGuard;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 随堂测验与错题 SM-2 间隔复练闭环服务：
 * 讲师基于已上传 PDF 教材一键生成绑定原页 BBox 坐标的随堂小测；
 * 学员作答强制经过未成年防沉迷闸门，错题自动回写热力雷达、错因诊断并进入 SM-2 间隔复习队列。
 */
@Service
public class QuizService {

    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<List<Integer>> INT_LIST_TYPE = new TypeReference<>() {
    };

    private final AcademicAccessGuard accessGuard;
    private final MinorSafetyGuard minorSafetyGuard;
    private final CoursewareService coursewareService;
    private final CoursewareMapper coursewareMapper;
    private final CoursewarePageBoxMapper pageBoxMapper;
    private final TextbookQuizGenerator quizGenerator;
    private final UsageBillingService usageBillingService;
    private final ErrorDiagnosisService errorDiagnosisService;
    private final QuizMapper quizMapper;
    private final QuizQuestionMapper questionMapper;
    private final QuizAttemptMapper attemptMapper;
    private final ReviewCardMapper reviewCardMapper;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public QuizService(
            AcademicAccessGuard accessGuard,
            MinorSafetyGuard minorSafetyGuard,
            CoursewareService coursewareService,
            CoursewareMapper coursewareMapper,
            CoursewarePageBoxMapper pageBoxMapper,
            TextbookQuizGenerator quizGenerator,
            UsageBillingService usageBillingService,
            ErrorDiagnosisService errorDiagnosisService,
            QuizMapper quizMapper,
            QuizQuestionMapper questionMapper,
            QuizAttemptMapper attemptMapper,
            ReviewCardMapper reviewCardMapper,
            ObjectMapper objectMapper,
            Clock clock) {
        this.accessGuard = accessGuard;
        this.minorSafetyGuard = minorSafetyGuard;
        this.coursewareService = coursewareService;
        this.coursewareMapper = coursewareMapper;
        this.pageBoxMapper = pageBoxMapper;
        this.quizGenerator = quizGenerator;
        this.usageBillingService = usageBillingService;
        this.errorDiagnosisService = errorDiagnosisService;
        this.quizMapper = quizMapper;
        this.questionMapper = questionMapper;
        this.attemptMapper = attemptMapper;
        this.reviewCardMapper = reviewCardMapper;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Transactional
    public QuizDetailView generateForClassroom(
            AuthUser actor,
            Long classroomId,
            Long coursewareId,
            String customTitle,
            Integer requestedCount) {
        return generateForClassroom(actor, classroomId, coursewareId, customTitle, requestedCount, false, true);
    }

    @Transactional
    public QuizDetailView generateForClassroom(
            AuthUser actor,
            Long classroomId,
            Long coursewareId,
            String customTitle,
            Integer requestedCount,
            boolean includeMultipleSelect,
            boolean allowPartialCredit) {
        accessGuard.requireInstructorOrAdmin(actor);
        // 幂等校验班级管理权与机构内教材归属，确保学员打开测验时有权限加载原页 PDF
        coursewareService.publishToClassroom(actor, coursewareId, classroomId);

        CoursewareEntity courseware = coursewareMapper.selectById(coursewareId);
        if (courseware == null || !courseware.getInstitutionId().equals(actor.institutionId())) {
            throw BizException.notFound("COURSEWARE_NOT_FOUND", "教材不存在或无权限访问");
        }

        List<CoursewarePageBoxEntity> boxes = pageBoxMapper.selectList(
                new LambdaQueryWrapper<CoursewarePageBoxEntity>()
                        .eq(CoursewarePageBoxEntity::getInstitutionId, actor.institutionId())
                        .eq(CoursewarePageBoxEntity::getCoursewareId, coursewareId)
                        .orderByAsc(CoursewarePageBoxEntity::getPageNo)
                        .orderByAsc(CoursewarePageBoxEntity::getBoxIndex));
        if (boxes.isEmpty()) {
            throw BizException.badRequest("COURSEWARE_EMPTY", "该教材暂无可出题的正文段落");
        }

        int count = requestedCount == null ? 3 : Math.max(1, Math.min(8, requestedCount));
        List<TextbookQuizGenerator.GeneratedQuestion> generated = quizGenerator.generate(
                courseware, boxes, count, includeMultipleSelect);
        if (generated.isEmpty()) {
            throw BizException.badRequest("QUIZ_GENERATE_EMPTY", "未能从教材生成有效试题");
        }

        LocalDateTime now = nowSeconds();
        String quizTitle = (customTitle == null || customTitle.isBlank())
                ? courseware.getTitle() + " · 随堂小测"
                : customTitle.strip();

        QuizEntity quiz = new QuizEntity();
        quiz.setInstitutionId(actor.institutionId());
        quiz.setClassroomId(classroomId);
        quiz.setCoursewareId(coursewareId);
        quiz.setCreatorId(actor.userId());
        quiz.setTitle(quizTitle);
        quiz.setQuestionCount(generated.size());
        quiz.setStatus("PUBLISHED");
        quiz.setCreatedAt(now);
        quizMapper.insert(quiz);

        List<QuizQuestionEntity> savedQuestions = new ArrayList<>(generated.size());
        for (int i = 0; i < generated.size(); i++) {
            TextbookQuizGenerator.GeneratedQuestion g = generated.get(i);
            CoursewarePageBoxEntity src = g.sourceBox();
            QuizQuestionEntity q = new QuizQuestionEntity();
            q.setQuizId(quiz.getId());
            q.setSeq(i + 1);
            q.setTopicName(g.topicName());
            q.setPrompt(g.prompt());
            q.setOptionsJson(toJson(g.options()));
            q.setQuestionType(QuizGrader.normalizeType(g.questionType()));
            q.setCorrectIndex(g.correctIndex());
            q.setCorrectIndicesJson(toJson(g.correctIndices()));
            q.setAllowPartialCredit(allowPartialCredit);
            q.setHintText(g.hintText());
            q.setExplanation(g.explanation());
            q.setSourceBoxId(src.getId());
            q.setSourcePage(src.getPageNo());
            q.setNormX(src.getNormX());
            q.setNormY(src.getNormY());
            q.setNormW(src.getNormW());
            q.setNormH(src.getNormH());
            q.setSourceExcerpt(src.getTextContent());
            questionMapper.insert(q);
            savedQuestions.add(q);
        }

        return toQuizDetailView(quiz, courseware.getTitle(), savedQuestions, true);
    }

    public List<QuizDetailView> listClassroomQuizzes(AuthUser actor, Long classroomId) {
        accessGuard.requireClassroomAccess(actor, classroomId);
        boolean includeAnswerKey = actor.role() == RoleType.INSTRUCTOR || actor.role() == RoleType.INSTITUTION_ADMIN;

        List<QuizEntity> quizzes = quizMapper.selectList(new LambdaQueryWrapper<QuizEntity>()
                .eq(QuizEntity::getInstitutionId, actor.institutionId())
                .eq(QuizEntity::getClassroomId, classroomId)
                .orderByDesc(QuizEntity::getCreatedAt)
                .orderByDesc(QuizEntity::getId));
        if (quizzes.isEmpty()) {
            return List.of();
        }

        Map<Long, String> cwTitles = loadCoursewareTitles(quizzes.stream().map(QuizEntity::getCoursewareId).distinct().toList());
        List<QuizDetailView> views = new ArrayList<>(quizzes.size());
        for (QuizEntity quiz : quizzes) {
            List<QuizQuestionEntity> qs = questionMapper.selectList(new LambdaQueryWrapper<QuizQuestionEntity>()
                    .eq(QuizQuestionEntity::getQuizId, quiz.getId())
                    .orderByAsc(QuizQuestionEntity::getSeq));
            views.add(toQuizDetailView(quiz, cwTitles.getOrDefault(quiz.getCoursewareId(), ""), qs, includeAnswerKey));
        }
        return views;
    }

    @Transactional
    public QuizSubmitResult submitQuiz(AuthUser actor, Long quizId, List<AnswerSubmission> submissions) {
        QuizEntity quiz = quizMapper.selectById(quizId);
        if (quiz == null || !quiz.getInstitutionId().equals(actor.institutionId())) {
            throw BizException.notFound("QUIZ_NOT_FOUND", "随堂测验不存在");
        }
        accessGuard.requireClassroomAccess(actor, quiz.getClassroomId());
        // 未成年防沉迷硬闸门：测验作答入口同样受每日配额与夜间休息时段约束
        minorSafetyGuard.enforceBeforeStudy(actor, quiz.getClassroomId(), null);

        List<QuizQuestionEntity> questions = questionMapper.selectList(new LambdaQueryWrapper<QuizQuestionEntity>()
                .eq(QuizQuestionEntity::getQuizId, quiz.getId())
                .orderByAsc(QuizQuestionEntity::getSeq));
        if (questions.isEmpty()) {
            throw BizException.badRequest("QUIZ_EMPTY", "测验暂无题目");
        }

        Map<Long, List<Integer>> answerMap = new HashMap<>();
        if (submissions != null) {
            for (AnswerSubmission sub : submissions) {
                if (sub.questionId() == null) {
                    continue;
                }
                List<Integer> choices = sub.resolvedIndices();
                if (!choices.isEmpty()) {
                    answerMap.put(sub.questionId(), choices);
                }
            }
        }

        CoursewareEntity cw = coursewareMapper.selectById(quiz.getCoursewareId());
        String cwTitle = cw == null ? "" : cw.getTitle();
        LocalDateTime now = nowSeconds();

        int correctCount = 0;
        BigDecimal earnedPoints = BigDecimal.ZERO;
        List<GradedQuestionResult> graded = new ArrayList<>(questions.size());
        for (QuizQuestionEntity q : questions) {
            List<String> options = parseOptions(q.getOptionsJson());
            String qType = resolveQuestionType(q);
            List<Integer> correctIndices = resolveCorrectIndices(q, options.size());
            boolean allowPartial = q.getAllowPartialCredit() == null || q.getAllowPartialCredit();
            List<Integer> selectedIndices = answerMap.getOrDefault(q.getId(), List.of());

            QuizGrader.GradeResult grade = QuizGrader.grade(
                    qType, correctIndices, selectedIndices, options.size(), allowPartial);
            earnedPoints = earnedPoints.add(grade.scoreRatio());

            if (grade.correct()) {
                correctCount++;
                advanceReviewCardIfPresent(actor, q, now);
            } else {
                usageBillingService.recordKnowledgeGap(
                        actor.institutionId(), quiz.getClassroomId(), quiz.getCoursewareId(), q.getTopicName());
                errorDiagnosisService.diagnoseAndRecord(
                        actor.institutionId(), quiz.getClassroomId(), actor.userId(), null, q.getTopicName(), q.getPrompt());
                enqueueMissedReviewCard(actor, quiz, q, now);
            }
            int primarySelected = grade.normalizedSelected().isEmpty() ? -1 : grade.normalizedSelected().getFirst();
            graded.add(new GradedQuestionResult(
                    q.getId(),
                    q.getSeq(),
                    qType,
                    q.getTopicName(),
                    primarySelected,
                    grade.normalizedSelected(),
                    q.getCorrectIndex(),
                    grade.normalizedCorrect(),
                    grade.correct(),
                    grade.scoreRatio(),
                    grade.gradeStatus(),
                    q.getHintText(),
                    q.getExplanation(),
                    toCitation(quiz.getCoursewareId(), cwTitle, q)
            ));
        }

        int total = questions.size();
        int scorePercent = (int) Math.round(earnedPoints.doubleValue() * 100.0 / total);

        QuizAttemptEntity attempt = new QuizAttemptEntity();
        attempt.setInstitutionId(actor.institutionId());
        attempt.setClassroomId(quiz.getClassroomId());
        attempt.setQuizId(quiz.getId());
        attempt.setStudentId(actor.userId());
        attempt.setTotalCount(total);
        attempt.setCorrectCount(correctCount);
        attempt.setEarnedPoints(earnedPoints);
        attempt.setScorePercent(scorePercent);
        attempt.setAnswersJson(toJson(answerMap));
        attempt.setCreatedAt(now);
        attemptMapper.insert(attempt);

        LocalDate today = minorSafetyGuard.resolveUsageDate(actor, quiz.getClassroomId());
        usageBillingService.recordUsage(
                actor.institutionId(), quiz.getClassroomId(), actor.userId(),
                today, 2, 1, 0L, 0L, BigDecimal.ZERO);
        minorSafetyGuard.recordRedisUsageIncrement(actor.institutionId(), actor.userId(), today, 2, 1);

        int dueReviews = countDueReviews(actor, quiz.getClassroomId(), now);
        return new QuizSubmitResult(attempt.getId(), quiz.getId(), total, correctCount, earnedPoints, scorePercent, dueReviews, graded);
    }

    public List<ReviewCardView> listDueReviewCards(AuthUser actor, Long classroomId) {
        accessGuard.requireClassroomAccess(actor, classroomId);
        LocalDateTime now = nowSeconds();
        List<ReviewCardEntity> cards = reviewCardMapper.selectList(new LambdaQueryWrapper<ReviewCardEntity>()
                .eq(ReviewCardEntity::getInstitutionId, actor.institutionId())
                .eq(ReviewCardEntity::getClassroomId, classroomId)
                .eq(ReviewCardEntity::getStudentId, actor.userId())
                .eq(ReviewCardEntity::getStatus, "DUE")
                .le(ReviewCardEntity::getNextReviewAt, now)
                .orderByAsc(ReviewCardEntity::getNextReviewAt)
                .orderByDesc(ReviewCardEntity::getWrongCount));
        if (cards.isEmpty()) {
            return List.of();
        }

        List<Long> qIds = cards.stream().map(ReviewCardEntity::getQuestionId).distinct().toList();
        Map<Long, QuizQuestionEntity> qMap = new HashMap<>();
        for (QuizQuestionEntity q : questionMapper.selectByIds(qIds)) {
            qMap.put(q.getId(), q);
        }
        Map<Long, String> cwTitles = loadCoursewareTitles(cards.stream().map(ReviewCardEntity::getCoursewareId).distinct().toList());

        List<ReviewCardView> views = new ArrayList<>(cards.size());
        for (ReviewCardEntity card : cards) {
            QuizQuestionEntity q = qMap.get(card.getQuestionId());
            if (q == null) {
                continue;
            }
            views.add(new ReviewCardView(
                    card.getId(),
                    card.getClassroomId(),
                    card.getCoursewareId(),
                    card.getQuestionId(),
                    resolveQuestionType(q),
                    card.getTopicName(),
                    q.getPrompt(),
                    parseOptions(q.getOptionsJson()),
                    q.getHintText(),
                    card.getRepetitions(),
                    card.getIntervalDays(),
                    card.getEaseFactor(),
                    card.getWrongCount(),
                    card.getNextReviewAt().toString(),
                    card.getStatus(),
                    toCitation(card.getCoursewareId(), cwTitles.getOrDefault(card.getCoursewareId(), ""), q)
            ));
        }
        return views;
    }

    @Transactional
    public ReviewSubmitResult submitReviewCard(AuthUser actor, Long cardId, int selectedIndex, boolean confident) {
        return submitReviewCard(actor, cardId, List.of(selectedIndex), confident);
    }

    @Transactional
    public ReviewSubmitResult submitReviewCard(
            AuthUser actor, Long cardId, List<Integer> selectedIndices, boolean confident) {
        ReviewCardEntity card = reviewCardMapper.selectById(cardId);
        if (card == null
                || !card.getInstitutionId().equals(actor.institutionId())
                || !card.getStudentId().equals(actor.userId())) {
            throw BizException.notFound("REVIEW_CARD_NOT_FOUND", "错题复习卡片不存在");
        }
        accessGuard.requireClassroomAccess(actor, card.getClassroomId());
        minorSafetyGuard.enforceBeforeStudy(actor, card.getClassroomId(), null);

        QuizQuestionEntity q = questionMapper.selectById(card.getQuestionId());
        if (q == null) {
            throw BizException.notFound("QUESTION_NOT_FOUND", "关联试题不存在");
        }
        CoursewareEntity cw = coursewareMapper.selectById(card.getCoursewareId());
        String cwTitle = cw == null ? "" : cw.getTitle();

        List<String> options = parseOptions(q.getOptionsJson());
        String qType = resolveQuestionType(q);
        List<Integer> correctIndices = resolveCorrectIndices(q, options.size());
        boolean allowPartial = q.getAllowPartialCredit() == null || q.getAllowPartialCredit();
        QuizGrader.GradeResult grade = QuizGrader.grade(
                qType, correctIndices, selectedIndices, options.size(), allowPartial);
        boolean correct = grade.correct();
        int quality = correct ? (confident ? 5 : 4) : 1;
        LocalDateTime now = nowSeconds();
        Sm2Scheduler.ReviewSchedule next = Sm2Scheduler.schedule(
                card.getRepetitions(), card.getIntervalDays(), card.getEaseFactor(), quality, now);

        card.setRepetitions(next.repetitions());
        card.setIntervalDays(next.intervalDays());
        card.setEaseFactor(next.easeFactor());
        card.setNextReviewAt(next.nextReviewAt());
        card.setLastReviewedAt(now);
        card.setStatus(next.status());
        if (!correct) {
            card.setWrongCount(card.getWrongCount() + 1);
            usageBillingService.recordKnowledgeGap(
                    actor.institutionId(), card.getClassroomId(), card.getCoursewareId(), card.getTopicName());
        }
        reviewCardMapper.updateById(card);

        LocalDate today = minorSafetyGuard.resolveUsageDate(actor, card.getClassroomId());
        usageBillingService.recordUsage(
                actor.institutionId(), card.getClassroomId(), actor.userId(),
                today, 1, 1, 0L, 0L, BigDecimal.ZERO);
        minorSafetyGuard.recordRedisUsageIncrement(actor.institutionId(), actor.userId(), today, 1, 1);

        return new ReviewSubmitResult(
                card.getId(),
                qType,
                correct,
                grade.scoreRatio(),
                grade.gradeStatus(),
                q.getCorrectIndex(),
                grade.normalizedCorrect(),
                q.getHintText(),
                q.getExplanation(),
                card.getRepetitions(),
                card.getIntervalDays(),
                card.getEaseFactor(),
                card.getNextReviewAt().toString(),
                card.getStatus(),
                toCitation(card.getCoursewareId(), cwTitle, q)
        );
    }

    private void enqueueMissedReviewCard(AuthUser actor, QuizEntity quiz, QuizQuestionEntity q, LocalDateTime now) {
        ReviewCardEntity existing = reviewCardMapper.selectOne(new LambdaQueryWrapper<ReviewCardEntity>()
                .eq(ReviewCardEntity::getStudentId, actor.userId())
                .eq(ReviewCardEntity::getQuestionId, q.getId()));
        if (existing == null) {
            ReviewCardEntity card = new ReviewCardEntity();
            card.setInstitutionId(actor.institutionId());
            card.setClassroomId(quiz.getClassroomId());
            card.setStudentId(actor.userId());
            card.setCoursewareId(quiz.getCoursewareId());
            card.setQuestionId(q.getId());
            card.setTopicName(q.getTopicName());
            card.setRepetitions(0);
            card.setIntervalDays(1);
            card.setEaseFactor(Sm2Scheduler.DEFAULT_EASE);
            card.setWrongCount(1);
            // 测验刚做错的题目立刻进入今日待复练清单，便于学生当堂订正
            card.setNextReviewAt(now);
            card.setStatus("DUE");
            reviewCardMapper.insert(card);
            return;
        }
        Sm2Scheduler.ReviewSchedule reset = Sm2Scheduler.schedule(
                existing.getRepetitions(), existing.getIntervalDays(), existing.getEaseFactor(), 1, now);
        existing.setRepetitions(reset.repetitions());
        existing.setIntervalDays(reset.intervalDays());
        existing.setEaseFactor(reset.easeFactor());
        existing.setWrongCount(existing.getWrongCount() + 1);
        existing.setNextReviewAt(now);
        existing.setStatus("DUE");
        reviewCardMapper.updateById(existing);
    }

    private void advanceReviewCardIfPresent(AuthUser actor, QuizQuestionEntity q, LocalDateTime now) {
        ReviewCardEntity existing = reviewCardMapper.selectOne(new LambdaQueryWrapper<ReviewCardEntity>()
                .eq(ReviewCardEntity::getStudentId, actor.userId())
                .eq(ReviewCardEntity::getQuestionId, q.getId()));
        if (existing == null) {
            return;
        }
        Sm2Scheduler.ReviewSchedule next = Sm2Scheduler.schedule(
                existing.getRepetitions(), existing.getIntervalDays(), existing.getEaseFactor(), 4, now);
        existing.setRepetitions(next.repetitions());
        existing.setIntervalDays(next.intervalDays());
        existing.setEaseFactor(next.easeFactor());
        existing.setNextReviewAt(next.nextReviewAt());
        existing.setLastReviewedAt(now);
        existing.setStatus(next.status());
        reviewCardMapper.updateById(existing);
    }

    private int countDueReviews(AuthUser actor, Long classroomId, LocalDateTime now) {
        Long cnt = reviewCardMapper.selectCount(new LambdaQueryWrapper<ReviewCardEntity>()
                .eq(ReviewCardEntity::getInstitutionId, actor.institutionId())
                .eq(ReviewCardEntity::getClassroomId, classroomId)
                .eq(ReviewCardEntity::getStudentId, actor.userId())
                .eq(ReviewCardEntity::getStatus, "DUE")
                .le(ReviewCardEntity::getNextReviewAt, now));
        return cnt == null ? 0 : cnt.intValue();
    }

    private LocalDateTime nowSeconds() {
        // 截断至秒级，避免 Linux 纳秒精度写入 MySQL/H2 TIMESTAMP 四舍五入导致 <= 比较漂移
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS);
    }

    private Map<Long, String> loadCoursewareTitles(List<Long> cwIds) {
        Map<Long, String> map = new HashMap<>();
        if (cwIds == null || cwIds.isEmpty()) {
            return map;
        }
        for (CoursewareEntity cw : coursewareMapper.selectByIds(cwIds)) {
            map.put(cw.getId(), cw.getTitle());
        }
        return map;
    }

    private QuizDetailView toQuizDetailView(
            QuizEntity quiz, String cwTitle, List<QuizQuestionEntity> questions, boolean includeAnswerKey) {
        List<QuizQuestionView> qViews = questions.stream()
                .map(q -> {
                    List<String> options = parseOptions(q.getOptionsJson());
                    String qType = resolveQuestionType(q);
                    List<Integer> correctIndices = resolveCorrectIndices(q, options.size());
                    return new QuizQuestionView(
                            q.getId(),
                            q.getSeq(),
                            qType,
                            q.getTopicName(),
                            q.getPrompt(),
                            options,
                            includeAnswerKey ? q.getCorrectIndex() : null,
                            includeAnswerKey ? correctIndices : null,
                            q.getAllowPartialCredit() == null || q.getAllowPartialCredit(),
                            q.getHintText(),
                            toCitation(quiz.getCoursewareId(), cwTitle, q)
                    );
                })
                .toList();
        return new QuizDetailView(
                quiz.getId(),
                quiz.getClassroomId(),
                quiz.getCoursewareId(),
                cwTitle,
                quiz.getTitle(),
                quiz.getQuestionCount(),
                quiz.getCreatedAt() == null ? "" : quiz.getCreatedAt().toString(),
                qViews
        );
    }

    private String resolveQuestionType(QuizQuestionEntity q) {
        return QuizGrader.normalizeType(q.getQuestionType());
    }

    private List<Integer> resolveCorrectIndices(QuizQuestionEntity q, int optionCount) {
        String json = q.getCorrectIndicesJson();
        if (json != null && !json.isBlank()) {
            try {
                List<Integer> parsed = objectMapper.readValue(json, INT_LIST_TYPE);
                List<Integer> normalized = QuizGrader.normalizeIndices(parsed, optionCount);
                if (!normalized.isEmpty()) {
                    return normalized;
                }
            } catch (RuntimeException ignored) {
                // 回退到旧版 single_choice correctIndex 字段
            }
        }
        return q.getCorrectIndex() == null ? List.of() : List.of(q.getCorrectIndex());
    }

    private static TutorCitation toCitation(Long coursewareId, String cwTitle, QuizQuestionEntity q) {
        return new TutorCitation(
                coursewareId,
                cwTitle,
                q.getSourcePage() == null ? 1 : q.getSourcePage(),
                q.getSourceBoxId() == null ? q.getId() : q.getSourceBoxId(),
                q.getSeq() == null ? 0 : q.getSeq(),
                "PARAGRAPH",
                q.getSourceExcerpt() == null ? "" : q.getSourceExcerpt(),
                q.getNormX() == null ? 0.0 : q.getNormX(),
                q.getNormY() == null ? 0.0 : q.getNormY(),
                q.getNormW() == null ? 0.0 : q.getNormW(),
                q.getNormH() == null ? 0.0 : q.getNormH(),
                1.0
        );
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (RuntimeException ex) {
            return "[]";
        }
    }

    private List<String> parseOptions(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, STRING_LIST_TYPE);
        } catch (RuntimeException ex) {
            return List.of();
        }
    }

    public record AnswerSubmission(Long questionId, Integer selectedIndex, List<Integer> selectedIndices) {
        public AnswerSubmission(Long questionId, Integer selectedIndex) {
            this(questionId, selectedIndex, null);
        }

        List<Integer> resolvedIndices() {
            if (selectedIndices != null && !selectedIndices.isEmpty()) {
                return selectedIndices;
            }
            return selectedIndex == null ? List.of() : List.of(selectedIndex);
        }
    }

    public record QuizQuestionView(
            Long id,
            int seq,
            String questionType,
            String topicName,
            String prompt,
            List<String> options,
            Integer correctIndex,
            List<Integer> correctIndices,
            boolean allowPartialCredit,
            String hintText,
            TutorCitation citation) {
    }

    public record QuizDetailView(
            Long id,
            Long classroomId,
            Long coursewareId,
            String coursewareTitle,
            String title,
            int questionCount,
            String createdAt,
            List<QuizQuestionView> questions) {
    }

    public record GradedQuestionResult(
            Long questionId,
            int seq,
            String questionType,
            String topicName,
            int selectedIndex,
            List<Integer> selectedIndices,
            int correctIndex,
            List<Integer> correctIndices,
            boolean correct,
            BigDecimal scoreRatio,
            String gradeStatus,
            String hintText,
            String explanation,
            TutorCitation citation) {
    }

    public record QuizSubmitResult(
            Long attemptId,
            Long quizId,
            int totalCount,
            int correctCount,
            BigDecimal earnedPoints,
            int scorePercent,
            int dueReviewCount,
            List<GradedQuestionResult> results) {
    }

    public record ReviewCardView(
            Long cardId,
            Long classroomId,
            Long coursewareId,
            Long questionId,
            String questionType,
            String topicName,
            String prompt,
            List<String> options,
            String hintText,
            int repetitions,
            int intervalDays,
            BigDecimal easeFactor,
            int wrongCount,
            String nextReviewAt,
            String status,
            TutorCitation citation) {
    }

    public record ReviewSubmitResult(
            Long cardId,
            String questionType,
            boolean correct,
            BigDecimal scoreRatio,
            String gradeStatus,
            int correctIndex,
            List<Integer> correctIndices,
            String hintText,
            String explanation,
            int repetitions,
            int intervalDays,
            BigDecimal easeFactor,
            String nextReviewAt,
            String status,
            TutorCitation citation) {
    }
}
