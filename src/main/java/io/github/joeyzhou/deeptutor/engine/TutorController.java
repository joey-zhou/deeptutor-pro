package io.github.joeyzhou.deeptutor.engine;

import io.github.joeyzhou.deeptutor.academic.AcademicAccessGuard;
import io.github.joeyzhou.deeptutor.academic.AuthUser;
import io.github.joeyzhou.deeptutor.common.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

@RestController
@RequestMapping("/api/tutor")
public class TutorController {

    private final AcademicAccessGuard accessGuard;
    private final TutorService tutorService;
    private final DeepTutorEngineAdapter upstreamAdapter;

    public TutorController(
            AcademicAccessGuard accessGuard,
            TutorService tutorService,
            DeepTutorEngineAdapter upstreamAdapter) {
        this.accessGuard = accessGuard;
        this.tutorService = tutorService;
        this.upstreamAdapter = upstreamAdapter;
    }

    @PostMapping("/ask")
    public ApiResponse<TutorService.TutorAskResponse> ask(@Valid @RequestBody TutorAskRequest request) {
        AuthUser actor = accessGuard.currentUser();
        return ApiResponse.ok(tutorService.ask(actor, request.classroomId(), request.coursewareId(), request.question()));
    }

    @PostMapping(value = "/ask/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter askStream(@Valid @RequestBody TutorAskRequest request) {
        AuthUser actor = accessGuard.currentUser();
        return tutorService.askStream(actor, request.classroomId(), request.coursewareId(), request.question());
    }

    @GetMapping("/history")
    public ApiResponse<List<TutorService.TutorTurnView>> history(
            @RequestParam("classroomId") Long classroomId,
            @RequestParam(value = "coursewareId", required = false) Long coursewareId) {
        AuthUser actor = accessGuard.currentUser();
        return ApiResponse.ok(tutorService.listHistory(actor, classroomId, coursewareId));
    }

    @GetMapping("/context-status")
    public ApiResponse<SessionContextBudgeter.BudgetSnapshot> contextStatus(
            @RequestParam("classroomId") Long classroomId,
            @RequestParam(value = "coursewareId", required = false) Long coursewareId) {
        AuthUser actor = accessGuard.currentUser();
        return ApiResponse.ok(tutorService.getContextBudget(actor, classroomId, coursewareId));
    }

    @PostMapping("/compact")
    public ApiResponse<TutorService.CompactionResultView> compact(@Valid @RequestBody CompactSessionRequest request) {
        AuthUser actor = accessGuard.currentUser();
        return ApiResponse.ok(tutorService.compactSession(
                actor, request.classroomId(), request.coursewareId(), request.keepRecentTurns()));
    }

    @GetMapping("/upstream-status")
    public ApiResponse<DeepTutorEngineAdapter.UpstreamStatusView> upstreamStatus() {
        AuthUser actor = accessGuard.currentUser();
        accessGuard.requireInstructorOrAdmin(actor);
        return ApiResponse.ok(upstreamAdapter.probeUpstreamStatus());
    }

    public record CompactSessionRequest(
            @NotNull(message = "班级ID不能为空") Long classroomId,
            Long coursewareId,
            Integer keepRecentTurns) {
    }

    public record TutorAskRequest(
            @NotNull(message = "班级ID不能为空") Long classroomId,
            Long coursewareId,
            @NotBlank(message = "提问内容不能为空") String question) {
    }
}
