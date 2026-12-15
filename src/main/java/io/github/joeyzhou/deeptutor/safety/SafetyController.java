package io.github.joeyzhou.deeptutor.safety;

import io.github.joeyzhou.deeptutor.academic.AcademicAccessGuard;
import io.github.joeyzhou.deeptutor.academic.AuthUser;
import io.github.joeyzhou.deeptutor.common.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/safety")
public class SafetyController {

    private final AcademicAccessGuard accessGuard;
    private final MinorSafetyGuard minorSafetyGuard;

    public SafetyController(AcademicAccessGuard accessGuard, MinorSafetyGuard minorSafetyGuard) {
        this.accessGuard = accessGuard;
        this.minorSafetyGuard = minorSafetyGuard;
    }

    @GetMapping("/status")
    public ApiResponse<MinorSafetyGuard.SafetyStatusView> status(
            @RequestParam(value = "studentId", required = false) Long studentId,
            @RequestParam(value = "classroomId", required = false) Long classroomId) {
        AuthUser actor = accessGuard.currentUser();
        return ApiResponse.ok(minorSafetyGuard.getStatus(actor, studentId, classroomId));
    }

    @PutMapping("/policy")
    public ApiResponse<SafetyPolicyEntity> upsertPolicy(@Valid @RequestBody UpsertPolicyRequest request) {
        AuthUser actor = accessGuard.currentUser();
        return ApiResponse.ok(minorSafetyGuard.upsertPolicy(
                actor,
                request.scopeType(),
                request.scopeId(),
                request.dailyLimitMinutes(),
                request.dailyLimitTurns(),
                request.curfewStart(),
                request.curfewEnd(),
                request.timezone() == null || request.timezone().isBlank() ? "Asia/Shanghai" : request.timezone(),
                request.enabled() == null || request.enabled()
        ));
    }

    public record UpsertPolicyRequest(
            @NotBlank(message = "策略作用域不能为空") String scopeType,
            Long scopeId,
            @Min(value = 1, message = "每日时长上限至少 1 分钟") int dailyLimitMinutes,
            @Min(value = 1, message = "每日轮次上限至少 1 轮") int dailyLimitTurns,
            @NotBlank(message = "宵禁开始时间不能为空") String curfewStart,
            @NotBlank(message = "宵禁结束时间不能为空") String curfewEnd,
            String timezone,
            Boolean enabled) {
    }
}
