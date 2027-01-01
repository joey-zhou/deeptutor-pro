package io.github.joeyzhou.deeptutor.courseware;

import io.github.joeyzhou.deeptutor.academic.AcademicAccessGuard;
import io.github.joeyzhou.deeptutor.academic.AuthUser;
import io.github.joeyzhou.deeptutor.common.ApiResponse;
import io.github.joeyzhou.deeptutor.common.BizException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

@RestController
@RequestMapping("/api/courseware")
public class CoursewareController {

    private final AcademicAccessGuard accessGuard;
    private final CoursewareService coursewareService;

    public CoursewareController(AcademicAccessGuard accessGuard, CoursewareService coursewareService) {
        this.accessGuard = accessGuard;
        this.coursewareService = coursewareService;
    }

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<CoursewareService.CoursewareView> upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "title", required = false) String title,
            @RequestParam(value = "classroomId", required = false) Long classroomId) {
        AuthUser actor = accessGuard.currentUser();
        try {
            return ApiResponse.ok(coursewareService.uploadPdf(
                    actor, title, file.getOriginalFilename(), file.getBytes(), classroomId));
        } catch (IOException ex) {
            throw BizException.badRequest("UPLOAD_READ_FAILED", "读取上传文件失败");
        }
    }

    @PostMapping("/{coursewareId}/publish")
    public ApiResponse<ClassroomCoursewareEntity> publish(
            @PathVariable Long coursewareId,
            @Valid @RequestBody PublishRequest request) {
        AuthUser actor = accessGuard.currentUser();
        return ApiResponse.ok(coursewareService.publishToClassroom(actor, coursewareId, request.classroomId()));
    }

    @GetMapping
    public ApiResponse<List<CoursewareService.CoursewareView>> listInstitution() {
        return ApiResponse.ok(coursewareService.listInstitutionCourseware(accessGuard.currentUser()));
    }

    @GetMapping("/index-stats")
    public ApiResponse<CoursewareService.IndexStatsView> indexStats() {
        return ApiResponse.ok(coursewareService.getIndexStats(accessGuard.currentUser()));
    }

    @DeleteMapping("/{coursewareId}")
    public ApiResponse<CoursewareService.CoursewareDeleteResult> delete(@PathVariable Long coursewareId) {
        return ApiResponse.ok(coursewareService.deleteCourseware(accessGuard.currentUser(), coursewareId));
    }

    @GetMapping("/classroom/{classroomId}")
    public ApiResponse<List<CoursewareService.CoursewareView>> listByClassroom(@PathVariable Long classroomId) {
        return ApiResponse.ok(coursewareService.listClassroomCourseware(accessGuard.currentUser(), classroomId));
    }

    @GetMapping("/{coursewareId}/boxes")
    public ApiResponse<List<CoursewarePageBoxEntity>> listBoxes(
            @PathVariable Long coursewareId,
            @RequestParam(value = "classroomId", required = false) Long classroomId,
            @RequestParam(value = "pageNo", required = false) Integer pageNo) {
        return ApiResponse.ok(coursewareService.listPageBoxes(
                accessGuard.currentUser(), coursewareId, classroomId, pageNo));
    }

    @GetMapping("/{coursewareId}/search")
    public ApiResponse<List<CoursewareCitationRetriever.ScoredBox>> searchBoxes(
            @PathVariable Long coursewareId,
            @RequestParam(value = "classroomId", required = false) Long classroomId,
            @RequestParam("query") String query,
            @RequestParam(value = "topK", defaultValue = "3") int topK) {
        return ApiResponse.ok(coursewareService.searchBoxes(
                accessGuard.currentUser(), coursewareId, classroomId, query, Math.min(topK, 10)));
    }

    @GetMapping("/{coursewareId}/file")
    public ResponseEntity<byte[]> downloadPdf(
            @PathVariable Long coursewareId,
            @RequestParam(value = "classroomId", required = false) Long classroomId) {
        CoursewareService.PdfDownload pdf = coursewareService.loadPdfBytes(
                accessGuard.currentUser(), coursewareId, classroomId);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_PDF);
        headers.setContentDisposition(ContentDisposition.inline()
                .filename(pdf.fileName(), StandardCharsets.UTF_8)
                .build());
        return ResponseEntity.ok().headers(headers).body(pdf.content());
    }

    public record PublishRequest(@NotNull(message = "班级ID不能为空") Long classroomId) {
    }
}
