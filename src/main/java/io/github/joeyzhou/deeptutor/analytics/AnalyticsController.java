package io.github.joeyzhou.deeptutor.analytics;

import io.github.joeyzhou.deeptutor.academic.AcademicAccessGuard;
import io.github.joeyzhou.deeptutor.common.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/analytics")
public class AnalyticsController {

    private final AcademicAccessGuard accessGuard;
    private final UsageBillingService usageBillingService;
    private final ErrorDiagnosisService errorDiagnosisService;

    public AnalyticsController(
            AcademicAccessGuard accessGuard,
            UsageBillingService usageBillingService,
            ErrorDiagnosisService errorDiagnosisService) {
        this.accessGuard = accessGuard;
        this.usageBillingService = usageBillingService;
        this.errorDiagnosisService = errorDiagnosisService;
    }

    @GetMapping("/institution/summary")
    public ApiResponse<UsageBillingService.InstitutionUsageSummary> institutionSummary() {
        return ApiResponse.ok(usageBillingService.getInstitutionSummary(accessGuard.currentUser()));
    }

    @GetMapping("/classroom/{classroomId}/gaps")
    public ApiResponse<List<KnowledgeGapEntity>> classroomGaps(@PathVariable Long classroomId) {
        return ApiResponse.ok(usageBillingService.listClassroomGaps(accessGuard.currentUser(), classroomId));
    }

    @GetMapping("/classroom/{classroomId}/radar")
    public ApiResponse<UsageBillingService.ClassroomRadarView> classroomRadar(@PathVariable Long classroomId) {
        return ApiResponse.ok(usageBillingService.getClassroomRadar(accessGuard.currentUser(), classroomId));
    }

    @GetMapping("/classroom/{classroomId}/error-diagnosis")
    public ApiResponse<ErrorDiagnosisService.ClassroomDiagnosisSummary> classroomDiagnosis(@PathVariable Long classroomId) {
        return ApiResponse.ok(errorDiagnosisService.getClassroomSummary(accessGuard.currentUser(), classroomId));
    }

    @GetMapping("/student/{studentId}/summary")
    public ApiResponse<UsageBillingService.StudentUsageSummary> studentSummary(@PathVariable Long studentId) {
        return ApiResponse.ok(usageBillingService.getStudentSummary(accessGuard.currentUser(), studentId));
    }

    @GetMapping("/guardian/weekly-report/{studentId}")
    public ApiResponse<UsageBillingService.GuardianWeeklyReport> guardianWeeklyReport(@PathVariable Long studentId) {
        return ApiResponse.ok(usageBillingService.getGuardianWeeklyReport(accessGuard.currentUser(), studentId));
    }
}
