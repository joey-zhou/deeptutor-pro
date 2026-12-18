package io.github.joeyzhou.deeptutor.academic;

import io.github.joeyzhou.deeptutor.common.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.List;

@RestController
@RequestMapping("/api/academic")
public class AcademicController {

    private final AcademicAccessGuard accessGuard;
    private final AcademicService academicService;
    private final RosterImportService rosterImportService;

    public AcademicController(
            AcademicAccessGuard accessGuard,
            AcademicService academicService,
            RosterImportService rosterImportService) {
        this.accessGuard = accessGuard;
        this.academicService = academicService;
        this.rosterImportService = rosterImportService;
    }

    @GetMapping("/institution")
    public ApiResponse<InstitutionEntity> institution() {
        return ApiResponse.ok(academicService.getInstitution(accessGuard.currentUser()));
    }

    @GetMapping("/classrooms")
    public ApiResponse<List<AcademicService.ClassroomView>> listClassrooms() {
        return ApiResponse.ok(academicService.listClassrooms(accessGuard.currentUser()));
    }

    @PostMapping("/classrooms")
    public ApiResponse<ClassroomEntity> createClassroom(@Valid @RequestBody CreateClassroomRequest request) {
        AuthUser actor = accessGuard.currentUser();
        return ApiResponse.ok(academicService.createClassroom(actor, request.name(), request.subject()));
    }

    @PostMapping("/classrooms/join")
    public ApiResponse<ClassroomEntity> joinClassroom(@Valid @RequestBody JoinClassroomRequest request) {
        AuthUser actor = accessGuard.currentUser();
        return ApiResponse.ok(academicService.joinByInviteCode(actor, request.inviteCode()));
    }

    @GetMapping("/classrooms/{classroomId}/members")
    public ApiResponse<List<AcademicService.MemberView>> classroomMembers(@PathVariable Long classroomId) {
        AuthUser actor = accessGuard.currentUser();
        return ApiResponse.ok(academicService.listClassroomMembers(actor, classroomId));
    }

    @PostMapping("/guardian-links")
    public ApiResponse<GuardianLinkEntity> bindGuardian(@Valid @RequestBody BindGuardianRequest request) {
        AuthUser actor = accessGuard.currentUser();
        return ApiResponse.ok(academicService.bindGuardian(
                actor, request.guardianId(), request.studentId(), request.relation()));
    }

    @GetMapping("/students")
    public ApiResponse<List<AcademicService.MemberView>> visibleStudents() {
        AuthUser actor = accessGuard.currentUser();
        return ApiResponse.ok(academicService.listStudentsVisibleToActor(actor));
    }

    @PostMapping("/classrooms/{classroomId}/roster-import")
    public ApiResponse<RosterImportService.RosterImportSummary> importRoster(
            @PathVariable Long classroomId,
            @Valid @RequestBody RosterImportRequest request) {
        AuthUser actor = accessGuard.currentUser();
        return ApiResponse.ok(rosterImportService.importCsv(actor, classroomId, request.csvContent()));
    }

    @GetMapping("/roster-template")
    public ResponseEntity<byte[]> downloadRosterTemplate() {
        accessGuard.requireInstructorOrAdmin(accessGuard.currentUser());
        byte[] bytes = RosterImportService.CSV_TEMPLATE.getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"roster-template.csv\"")
                .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
                .body(bytes);
    }

    public record CreateClassroomRequest(
            @NotBlank(message = "班级名称不能为空") String name,
            String subject) {
    }

    public record RosterImportRequest(
            @NotBlank(message = "CSV内容不能为空") String csvContent) {
    }

    public record JoinClassroomRequest(
            @NotBlank(message = "邀请码不能为空") String inviteCode) {
    }

    public record BindGuardianRequest(
            @NotNull(message = "家长ID不能为空") Long guardianId,
            @NotNull(message = "学员ID不能为空") Long studentId,
            String relation) {
    }
}
