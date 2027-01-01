package io.github.joeyzhou.deeptutor.quiz;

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
import io.github.joeyzhou.deeptutor.common.PasswordHashUtil;
import io.github.joeyzhou.deeptutor.courseware.CoursewareService;
import io.github.joeyzhou.deeptutor.safety.MinorSafetyGuard;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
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
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class QuizAndSpacedRepetitionTest {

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
    private QuizService quizService;

    @Test
    void schedulesSm2IntervalsAccuratelyAndEnforcesEaseFloor() {
        LocalDateTime t0 = LocalDateTime.of(2026, 12, 17, 10, 0);

        Sm2Scheduler.ReviewSchedule r1 = Sm2Scheduler.schedule(0, 1, Sm2Scheduler.DEFAULT_EASE, 5, t0);
        assertThat(r1.repetitions()).isEqualTo(1);
        assertThat(r1.intervalDays()).isEqualTo(1);
        assertThat(r1.easeFactor()).isEqualByComparingTo("2.60");
        assertThat(r1.status()).isEqualTo("DUE");

        Sm2Scheduler.ReviewSchedule r2 = Sm2Scheduler.schedule(r1.repetitions(), r1.intervalDays(), r1.easeFactor(), 5, t0);
        assertThat(r2.repetitions()).isEqualTo(2);
        assertThat(r2.intervalDays()).isEqualTo(6);

        Sm2Scheduler.ReviewSchedule r3 = Sm2Scheduler.schedule(r2.repetitions(), r2.intervalDays(), r2.easeFactor(), 5, t0);
        assertThat(r3.repetitions()).isEqualTo(3);
        assertThat(r3.intervalDays()).isGreaterThanOrEqualTo(14);
        assertThat(r3.status()).isEqualTo("MASTERED");

        // 答错重置复习次数并将难度系数下限钳位在 1.30
        Sm2Scheduler.ReviewSchedule fail = Sm2Scheduler.schedule(3, 16, new BigDecimal("1.35"), 0, t0);
        assertThat(fail.repetitions()).isZero();
        assertThat(fail.intervalDays()).isEqualTo(1);
        assertThat(fail.easeFactor()).isEqualByComparingTo("1.30");
        assertThat(fail.status()).isEqualTo("DUE");
    }

    @Test
    void generatesPdfGroundedQuizFeedsRadarAndSm2ReviewsAndBlocksMinorOverQuota() throws IOException {
        InstitutionEntity instA = createInstitution("quiz-inst-a");
        InstitutionEntity instB = createInstitution("quiz-inst-b");

        AuthUser teacherA = createUser(instA.getId(), "teacher_qz", RoleType.INSTRUCTOR, AudienceType.AUDIENCE_ADULT);
        AuthUser studentA = createUser(instA.getId(), "student_qz", RoleType.STUDENT, AudienceType.AUDIENCE_ADULT);
        AuthUser childA = createUser(instA.getId(), "child_qz", RoleType.STUDENT, AudienceType.AUDIENCE_CHILD);
        AuthUser outsiderB = createUser(instB.getId(), "outsider_qz", RoleType.STUDENT, AudienceType.AUDIENCE_ADULT);

        ClassroomEntity classA = academicService.createClassroom(teacherA, "几何巩固班", "数学");
        academicService.joinByInviteCode(studentA, classA.getInviteCode());
        academicService.joinByInviteCode(childA, classA.getInviteCode());

        byte[] pdfBytes = buildTwoPagePdf();
        CoursewareService.CoursewareView cw = coursewareService.uploadPdf(
                teacherA, "Quadratic Vertex Notes", "quadratic.pdf", pdfBytes, classA.getId());

        // 1. 讲师一键基于 PDF 坐标生成随堂测验（包含原页 BBox 与答案）
        QuizService.QuizDetailView generated = quizService.generateForClassroom(
                teacherA, classA.getId(), cw.id(), null, 2);
        assertThat(generated.questions()).hasSize(2);
        assertThat(generated.questions().getFirst().correctIndex()).isNotNull();
        assertThat(generated.questions().getFirst().citation().pageNo()).isGreaterThanOrEqualTo(1);
        assertThat(generated.questions().getFirst().citation().normW()).isGreaterThan(0.0);

        // 2. 学员端拉取列表不得泄露正确答案，跨机构学员直接拦截
        List<QuizService.QuizDetailView> studentQuizzes = quizService.listClassroomQuizzes(studentA, classA.getId());
        assertThat(studentQuizzes).hasSize(1);
        assertThat(studentQuizzes.getFirst().questions())
                .allSatisfy(q -> assertThat(q.correctIndex()).isNull());

        assertThatThrownBy(() -> quizService.listClassroomQuizzes(outsiderB, classA.getId()))
                .isInstanceOf(BizException.class)
                .extracting(ex -> ((BizException) ex).getCode())
                .isEqualTo("CROSS_INSTITUTION_DENIED");

        // 3. 学员提交测验（第 1 题答错，第 2 题答对）-> 回写热力雷达并生成 SM-2 待复练错题卡
        QuizService.QuizQuestionView q1 = generated.questions().get(0);
        QuizService.QuizQuestionView q2 = generated.questions().get(1);
        int wrongChoice = (q1.correctIndex() + 1) % q1.options().size();

        QuizService.QuizSubmitResult result = quizService.submitQuiz(studentA, generated.id(), List.of(
                new QuizService.AnswerSubmission(q1.id(), wrongChoice),
                new QuizService.AnswerSubmission(q2.id(), q2.correctIndex())
        ));
        assertThat(result.correctCount()).isEqualTo(1);
        assertThat(result.scorePercent()).isEqualTo(50);
        assertThat(result.dueReviewCount()).isEqualTo(1);
        assertThat(result.results().get(0).correct()).isFalse();
        assertThat(result.results().get(0).citation().pageNo()).isEqualTo(q1.citation().pageNo());

        UsageBillingService.ClassroomRadarView radar = usageBillingService.getClassroomRadar(teacherA, classA.getId());
        assertThat(radar.axes()).isNotEmpty();

        // 4. 学员完成 SM-2 错题复练 -> 推迟到 1 天后，今日待复练清零
        List<QuizService.ReviewCardView> dueCards = quizService.listDueReviewCards(studentA, classA.getId());
        assertThat(dueCards).hasSize(1);
        QuizService.ReviewSubmitResult reviewRes = quizService.submitReviewCard(
                studentA, dueCards.getFirst().cardId(), q1.correctIndex(), true);
        assertThat(reviewRes.correct()).isTrue();
        assertThat(reviewRes.repetitions()).isEqualTo(1);
        assertThat(reviewRes.intervalDays()).isEqualTo(1);
        assertThat(quizService.listDueReviewCards(studentA, classA.getId())).isEmpty();

        // 5. 未成年学员超日配额后，测验提交入口同样硬阻断 HTTP 429
        safetyGuard.upsertPolicy(teacherA, "STUDENT", childA.userId(), 2, 1, "00:00", "00:00", "Asia/Shanghai", true);
        quizService.submitQuiz(childA, generated.id(), List.of(
                new QuizService.AnswerSubmission(q1.id(), q1.correctIndex()),
                new QuizService.AnswerSubmission(q2.id(), q2.correctIndex())
        ));
        assertThatThrownBy(() -> quizService.submitQuiz(childA, generated.id(), List.of(
                new QuizService.AnswerSubmission(q1.id(), q1.correctIndex())
        )))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> {
                    BizException biz = (BizException) ex;
                    assertThat(biz.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(biz.getCode()).startsWith("MINOR_");
                });
    }

    @Test
    void gradesMultipleSelectRulesAndRunsEndToEndMultiSelectQuiz() throws IOException {
        // 1. 纯算法判分边界：全对满分 / 漏选无错选给部分分 / 禁用部分分给零分 / 含错选严判零分
        QuizGrader.GradeResult full = QuizGrader.grade(
                QuizGrader.TYPE_MULTIPLE, List.of(0, 2), List.of(2, 0, 0), 4, true);
        assertThat(full.correct()).isTrue();
        assertThat(full.scoreRatio()).isEqualByComparingTo("1.00");
        assertThat(full.gradeStatus()).isEqualTo(QuizGrader.STATUS_FULL);

        QuizGrader.GradeResult partial = QuizGrader.grade(
                QuizGrader.TYPE_MULTIPLE, List.of(0, 2), List.of(0), 4, true);
        assertThat(partial.correct()).isFalse();
        assertThat(partial.scoreRatio()).isEqualByComparingTo("0.50");
        assertThat(partial.gradeStatus()).isEqualTo(QuizGrader.STATUS_PARTIAL);

        QuizGrader.GradeResult strictPartial = QuizGrader.grade(
                QuizGrader.TYPE_MULTIPLE, List.of(0, 2), List.of(0), 4, false);
        assertThat(strictPartial.correct()).isFalse();
        assertThat(strictPartial.scoreRatio()).isEqualByComparingTo("0.00");
        assertThat(strictPartial.gradeStatus()).isEqualTo(QuizGrader.STATUS_WRONG);

        QuizGrader.GradeResult withWrong = QuizGrader.grade(
                QuizGrader.TYPE_MULTIPLE, List.of(0, 2), List.of(0, 1, 2), 4, true);
        assertThat(withWrong.correct()).isFalse();
        assertThat(withWrong.scoreRatio()).isEqualByComparingTo("0.00");
        assertThat(withWrong.gradeStatus()).isEqualTo(QuizGrader.STATUS_WRONG);

        // 2. 端到端生成含多选题随堂测验并校验部分得分与错题入队
        InstitutionEntity inst = createInstitution("quiz-multi-inst");
        AuthUser teacher = createUser(inst.getId(), "teacher_ms", RoleType.INSTRUCTOR, AudienceType.AUDIENCE_ADULT);
        AuthUser student = createUser(inst.getId(), "student_ms", RoleType.STUDENT, AudienceType.AUDIENCE_ADULT);
        ClassroomEntity classroom = academicService.createClassroom(teacher, "多选进阶班", "数学");
        academicService.joinByInviteCode(student, classroom.getInviteCode());
        CoursewareService.CoursewareView cw = coursewareService.uploadPdf(
                teacher, "Quadratic Multi", "quad-multi.pdf", buildTwoPagePdf(), classroom.getId());

        QuizService.QuizDetailView quiz = quizService.generateForClassroom(
                teacher, classroom.getId(), cw.id(), "多选测验", 2, true, true);
        QuizService.QuizQuestionView singleQ = quiz.questions().get(0);
        QuizService.QuizQuestionView multiQ = quiz.questions().get(1);
        assertThat(multiQ.questionType()).isEqualTo(QuizGrader.TYPE_MULTIPLE);
        assertThat(multiQ.correctIndices()).hasSize(2);

        // 第 1 题单选全对 (1.00) + 第 2 题多选只选 1 项正确项 (0.50) => 总分 1.50 / 2 => 75 分
        QuizService.QuizSubmitResult res = quizService.submitQuiz(student, quiz.id(), List.of(
                new QuizService.AnswerSubmission(singleQ.id(), singleQ.correctIndex()),
                new QuizService.AnswerSubmission(multiQ.id(), null, List.of(multiQ.correctIndices().getFirst()))
        ));
        assertThat(res.correctCount()).isEqualTo(1);
        assertThat(res.earnedPoints()).isEqualByComparingTo("1.50");
        assertThat(res.scorePercent()).isEqualTo(75);
        assertThat(res.results().get(1).gradeStatus()).isEqualTo(QuizGrader.STATUS_PARTIAL);
        assertThat(res.dueReviewCount()).isEqualTo(1);

        // 错题复练卡片透传多选题型，全选正确后移出今日待复练
        List<QuizService.ReviewCardView> due = quizService.listDueReviewCards(student, classroom.getId());
        assertThat(due).hasSize(1);
        assertThat(due.getFirst().questionType()).isEqualTo(QuizGrader.TYPE_MULTIPLE);
        QuizService.ReviewSubmitResult fixed = quizService.submitReviewCard(
                student, due.getFirst().cardId(), multiQ.correctIndices(), true);
        assertThat(fixed.correct()).isTrue();
        assertThat(fixed.scoreRatio()).isEqualByComparingTo("1.00");
        assertThat(quizService.listDueReviewCards(student, classroom.getId())).isEmpty();
    }

    private InstitutionEntity createInstitution(String code) {
        InstitutionEntity inst = new InstitutionEntity();
        inst.setCode(code);
        inst.setName("Inst " + code);
        inst.setCreditBalanceCents(10_000L);
        inst.setStatus("ACTIVE");
        institutionMapper.insert(inst);
        return inst;
    }

    private AuthUser createUser(Long instId, String username, RoleType role, AudienceType audience) {
        UserEntity user = new UserEntity();
        user.setInstitutionId(instId);
        user.setUsername(username);
        user.setDisplayName(username);
        user.setPasswordHash(PasswordHashUtil.hash("demo1234"));
        user.setRole(role.name());
        user.setAudienceType(audience.name());
        user.setStatus("ACTIVE");
        userMapper.insert(user);
        return new AuthUser(user.getId(), instId, username, username, role, audience);
    }

    private static byte[] buildTwoPagePdf() throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);

            PDPage p1 = new PDPage();
            doc.addPage(p1);
            try (PDPageContentStream cs = new PDPageContentStream(doc, p1)) {
                cs.beginText();
                cs.setFont(font, 15);
                cs.newLineAtOffset(50, 720);
                cs.showText("Chapter 1 Vertex Form of Quadratic Function");
                cs.setFont(font, 11);
                cs.newLineAtOffset(0, -30);
                cs.showText("Vertex form y = a(x - h)^2 + k directly reveals vertex (h, k) and axis x = h.");
                cs.endText();
            }

            PDPage p2 = new PDPage();
            doc.addPage(p2);
            try (PDPageContentStream cs = new PDPageContentStream(doc, p2)) {
                cs.beginText();
                cs.setFont(font, 15);
                cs.newLineAtOffset(50, 720);
                cs.showText("Chapter 2 Discriminant and Real Roots");
                cs.setFont(font, 11);
                cs.newLineAtOffset(0, -30);
                cs.showText("When discriminant b^2 - 4ac > 0, the quadratic equation has two distinct real roots.");
                cs.endText();
            }

            doc.save(out);
            return out.toByteArray();
        }
    }
}
