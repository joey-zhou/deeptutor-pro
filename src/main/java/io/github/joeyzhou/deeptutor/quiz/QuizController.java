package io.github.joeyzhou.deeptutor.quiz;

import io.github.joeyzhou.deeptutor.academic.AcademicAccessGuard;
import io.github.joeyzhou.deeptutor.academic.AuthUser;
import io.github.joeyzhou.deeptutor.common.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/quiz")
public class QuizController {

    private final AcademicAccessGuard accessGuard;
    private final QuizService quizService;

    public QuizController(AcademicAccessGuard accessGuard, QuizService quizService) {
        this.accessGuard = accessGuard;
        this.quizService = quizService;
    }

    @PostMapping("/generate")
    public ApiResponse<QuizService.QuizDetailView> generate(@Valid @RequestBody GenerateQuizRequest request) {
        AuthUser actor = accessGuard.currentUser();
        boolean includeMulti = Boolean.TRUE.equals(request.includeMultipleSelect());
        boolean allowPartial = request.allowPartialCredit() == null || request.allowPartialCredit();
        return ApiResponse.ok(quizService.generateForClassroom(
                actor,
                request.classroomId(),
                request.coursewareId(),
                request.title(),
                request.questionCount(),
                includeMulti,
                allowPartial));
    }

    @GetMapping("/classroom/{classroomId}")
    public ApiResponse<List<QuizService.QuizDetailView>> listByClassroom(@PathVariable("classroomId") Long classroomId) {
        AuthUser actor = accessGuard.currentUser();
        return ApiResponse.ok(quizService.listClassroomQuizzes(actor, classroomId));
    }

    @PostMapping("/{quizId}/submit")
    public ApiResponse<QuizService.QuizSubmitResult> submitQuiz(
            @PathVariable("quizId") Long quizId,
            @Valid @RequestBody SubmitQuizRequest request) {
        AuthUser actor = accessGuard.currentUser();
        return ApiResponse.ok(quizService.submitQuiz(actor, quizId, request.answers()));
    }

    @GetMapping("/reviews/due")
    public ApiResponse<List<QuizService.ReviewCardView>> listDueReviews(
            @RequestParam("classroomId") Long classroomId) {
        AuthUser actor = accessGuard.currentUser();
        return ApiResponse.ok(quizService.listDueReviewCards(actor, classroomId));
    }

    @PostMapping("/reviews/{cardId}/submit")
    public ApiResponse<QuizService.ReviewSubmitResult> submitReview(
            @PathVariable("cardId") Long cardId,
            @RequestBody SubmitReviewRequest request) {
        AuthUser actor = accessGuard.currentUser();
        boolean confident = Boolean.TRUE.equals(request.confident());
        List<Integer> choices = (request.selectedIndices() != null && !request.selectedIndices().isEmpty())
                ? request.selectedIndices()
                : (request.selectedIndex() == null ? List.of() : List.of(request.selectedIndex()));
        return ApiResponse.ok(quizService.submitReviewCard(actor, cardId, choices, confident));
    }

    public record GenerateQuizRequest(
            @NotNull(message = "班级ID不能为空") Long classroomId,
            @NotNull(message = "教材ID不能为空") Long coursewareId,
            String title,
            Integer questionCount,
            Boolean includeMultipleSelect,
            Boolean allowPartialCredit) {
    }

    public record SubmitQuizRequest(
            @NotEmpty(message = "请至少作答一道题") List<QuizService.AnswerSubmission> answers) {
    }

    public record SubmitReviewRequest(
            Integer selectedIndex,
            List<Integer> selectedIndices,
            Boolean confident) {
    }
}
