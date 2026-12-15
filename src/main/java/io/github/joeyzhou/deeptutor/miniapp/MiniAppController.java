package io.github.joeyzhou.deeptutor.miniapp;

import io.github.joeyzhou.deeptutor.academic.AcademicAccessGuard;
import io.github.joeyzhou.deeptutor.academic.ClassroomEntity;
import io.github.joeyzhou.deeptutor.common.ApiResponse;
import io.github.joeyzhou.deeptutor.engine.TutorService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;

@RestController
@RequestMapping("/api/miniapp")
public class MiniAppController {

    private final AcademicAccessGuard accessGuard;
    private final MiniAppService miniAppService;

    public MiniAppController(AcademicAccessGuard accessGuard, MiniAppService miniAppService) {
        this.accessGuard = accessGuard;
        this.miniAppService = miniAppService;
    }

    @PostMapping("/auth/code-login")
    public ApiResponse<MiniAppService.MiniAppLoginResult> codeLogin(@Valid @RequestBody CodeLoginRequest request) {
        return ApiResponse.ok(miniAppService.codeLogin(
                request.institutionCode(), request.wxCode(), request.username(), request.password()));
    }

    @PostMapping("/classrooms/scan-join")
    public ApiResponse<ClassroomEntity> scanJoin(@Valid @RequestBody ScanJoinRequest request) {
        return ApiResponse.ok(miniAppService.scanJoin(accessGuard.currentUser(), request.qrPayload()));
    }

    @PostMapping("/homework/ask")
    public ApiResponse<TutorService.TutorAskResponse> askHomework(@Valid @RequestBody HomeworkAskRequest request) {
        return ApiResponse.ok(miniAppService.askHomework(
                accessGuard.currentUser(),
                request.classroomId(),
                request.coursewareId(),
                request.question(),
                request.photoOcrText(),
                request.voiceMinutes()
        ));
    }

    @GetMapping("/guardian/weekly-digest/{studentId}")
    public ApiResponse<MiniAppService.GuardianMiniAppDigest> guardianDigest(@PathVariable Long studentId) {
        return ApiResponse.ok(miniAppService.getGuardianDigest(accessGuard.currentUser(), studentId));
    }

    public record CodeLoginRequest(
            @NotBlank String institutionCode,
            @NotBlank String wxCode,
            String username,
            String password) {
    }

    public record ScanJoinRequest(@NotBlank String qrPayload) {
    }

    public record HomeworkAskRequest(
            @NotNull Long classroomId,
            Long coursewareId,
            @NotBlank String question,
            String photoOcrText,
            BigDecimal voiceMinutes) {
    }
}
