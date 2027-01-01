package io.github.joeyzhou.deeptutor.academic;

import io.github.joeyzhou.deeptutor.common.BizException;
import io.github.joeyzhou.deeptutor.common.PasswordHashUtil;
import io.github.joeyzhou.deeptutor.courseware.CoursewareService;
import io.github.joeyzhou.deeptutor.quiz.QuizService;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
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
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class AcademicIsolationTest {

    @Autowired
    private InstitutionMapper institutionMapper;
    @Autowired
    private UserMapper userMapper;
    @Autowired
    private AcademicService academicService;
    @Autowired
    private AcademicAccessGuard accessGuard;
    @Autowired
    private CoursewareService coursewareService;
    @Autowired
    private QuizService quizService;
    @Autowired
    private RosterImportService rosterImportService;

    @Test
    void enforcesCrossInstitutionAndFourTierBoundaries() throws IOException {
        InstitutionEntity instA = createInstitution("inst-a", "机构A");
        InstitutionEntity instB = createInstitution("inst-b", "机构B");

        AuthUser adminA = createUser(instA.getId(), "adminA", RoleType.INSTITUTION_ADMIN, AudienceType.AUDIENCE_ADULT);
        AuthUser teacherA1 = createUser(instA.getId(), "teacherA1", RoleType.INSTRUCTOR, AudienceType.AUDIENCE_ADULT);
        AuthUser teacherA2 = createUser(instA.getId(), "teacherA2", RoleType.INSTRUCTOR, AudienceType.AUDIENCE_ADULT);
        AuthUser studentA1 = createUser(instA.getId(), "studentA1", RoleType.STUDENT, AudienceType.AUDIENCE_CHILD);
        AuthUser studentA2 = createUser(instA.getId(), "studentA2", RoleType.STUDENT, AudienceType.AUDIENCE_ADULT);
        AuthUser guardianA1 = createUser(instA.getId(), "guardianA1", RoleType.GUARDIAN, AudienceType.AUDIENCE_ADULT);

        AuthUser adminB = createUser(instB.getId(), "adminB", RoleType.INSTITUTION_ADMIN, AudienceType.AUDIENCE_ADULT);
        AuthUser studentB = createUser(instB.getId(), "studentB", RoleType.STUDENT, AudienceType.AUDIENCE_ADULT);

        ClassroomEntity classA1 = academicService.createClassroom(teacherA1, "高一数学班", "数学");

        // 跨机构管理员禁止读取机构 A 的班级与学员
        assertThatThrownBy(() -> academicService.listClassroomMembers(adminB, classA1.getId()))
                .isInstanceOf(BizException.class)
                .extracting(ex -> ((BizException) ex).getCode())
                .isEqualTo("CROSS_INSTITUTION_DENIED");
        assertThatThrownBy(() -> accessGuard.requireStudentDataAccess(adminB, studentA1.userId()))
                .isInstanceOf(BizException.class)
                .extracting(ex -> ((BizException) ex).getStatus())
                .isEqualTo(HttpStatus.FORBIDDEN);

        // 跨机构学员即便持有邀请码也严禁入班
        assertThatThrownBy(() -> academicService.joinByInviteCode(studentB, classA1.getInviteCode()))
                .isInstanceOf(BizException.class)
                .extracting(ex -> ((BizException) ex).getCode())
                .isEqualTo("CROSS_INSTITUTION_DENIED");

        // 同机构未入班学员禁止查看班级成员，合法入班后放行
        assertThatThrownBy(() -> academicService.listClassroomMembers(studentA1, classA1.getId()))
                .isInstanceOf(BizException.class)
                .extracting(ex -> ((BizException) ex).getCode())
                .isEqualTo("CLASSROOM_ACCESS_DENIED");
        academicService.joinByInviteCode(studentA1, classA1.getInviteCode());
        assertThat(academicService.listClassroomMembers(studentA1, classA1.getId()))
                .extracting(AcademicService.MemberView::userId)
                .contains(teacherA1.userId(), studentA1.userId());

        // 同机构其他讲师不可管理非本人班级，机构管理员可管理全机构班级
        assertThatThrownBy(() -> accessGuard.requireClassroomManageAccess(teacherA2, classA1.getId()))
                .isInstanceOf(BizException.class)
                .extracting(ex -> ((BizException) ex).getCode())
                .isEqualTo("CLASSROOM_MANAGE_DENIED");
        assertThat(accessGuard.requireClassroomManageAccess(adminA, classA1.getId()).getId())
                .isEqualTo(classA1.getId());

        // 家长仅能访问已绑定学员与所在班级，严禁查看未绑定学员或建班
        academicService.bindGuardian(teacherA1, guardianA1.userId(), studentA1.userId(), "MOTHER");
        assertThat(accessGuard.requireStudentDataAccess(guardianA1, studentA1.userId()).userId())
                .isEqualTo(studentA1.userId());
        assertThat(academicService.listClassrooms(guardianA1))
                .extracting(AcademicService.ClassroomView::id)
                .containsExactly(classA1.getId());
        assertThatThrownBy(() -> accessGuard.requireStudentDataAccess(guardianA1, studentA2.userId()))
                .isInstanceOf(BizException.class)
                .extracting(ex -> ((BizException) ex).getCode())
                .isEqualTo("GUARDIAN_ACCESS_DENIED");
        assertThatThrownBy(() -> academicService.createClassroom(guardianA1, "非法班级", "数学"))
                .isInstanceOf(BizException.class)
                .extracting(ex -> ((BizException) ex).getCode())
                .isEqualTo("ROLE_DENIED");

        // 机构 B 管理员班级列表严禁泄露机构 A 班级
        List<AcademicService.ClassroomView> instBClasses = academicService.listClassrooms(adminB);
        assertThat(instBClasses).isEmpty();

        // 教材发布前学员不可见，跨机构不可见；发布至班级后仅本班学员可读坐标与原文
        CoursewareService.CoursewareView cw = coursewareService.uploadPdf(
                teacherA1, "二次函数讲义", "quadratic.pdf", minimalPdf("Quadratic formula discriminant"), null);
        assertThatThrownBy(() -> coursewareService.listPageBoxes(studentA1, cw.id(), classA1.getId(), null))
                .isInstanceOf(BizException.class)
                .extracting(ex -> ((BizException) ex).getCode())
                .isEqualTo("COURSEWARE_NOT_PUBLISHED");
        assertThatThrownBy(() -> coursewareService.listPageBoxes(adminB, cw.id(), null, null))
                .isInstanceOf(BizException.class)
                .extracting(ex -> ((BizException) ex).getCode())
                .isEqualTo("CROSS_INSTITUTION_DENIED");

        coursewareService.publishToClassroom(teacherA1, cw.id(), classA1.getId());
        assertThat(coursewareService.listPageBoxes(studentA1, cw.id(), classA1.getId(), null)).isNotEmpty();
        assertThatThrownBy(() -> coursewareService.listPageBoxes(studentA2, cw.id(), null, null))
                .isInstanceOf(BizException.class)
                .extracting(ex -> ((BizException) ex).getCode())
                .isEqualTo("COURSEWARE_ACCESS_DENIED");

        // 机构级 CSV 花名册批量导入：UTF-8 BOM + 中文表头 + 引号姓名 + 家长自动绑定 + 拒绝覆写讲师账号 + 幂等重导 + 跨机构拦截
        String csv = "\uFEFF账号,姓名,人群类型,初始密码,家长账号,家长姓名\r\n"
                + "csv_stu_1,\"王,小明\",未成年,pass9999,csv_parent_1,王家长\r\n"
                + "teacherA1,试图覆写讲师,成年,pass9999,,\r\n";
        RosterImportService.RosterImportSummary imported = rosterImportService.importCsv(teacherA1, classA1.getId(), csv);
        assertThat(imported.createdStudents()).isEqualTo(1);
        assertThat(imported.enrolledCount()).isEqualTo(1);
        assertThat(imported.guardianLinksCreated()).isEqualTo(1);
        assertThat(imported.skippedRows()).hasSize(1);
        assertThat(imported.skippedRows().getFirst().identifier()).isEqualTo("teacherA1");

        // 重复导入幂等，不重复入班或建档
        RosterImportService.RosterImportSummary reimported = rosterImportService.importCsv(teacherA1, classA1.getId(), csv);
        assertThat(reimported.createdStudents()).isZero();
        assertThat(reimported.reusedStudents()).isEqualTo(1);
        assertThat(reimported.enrolledCount()).isZero();
        assertThat(reimported.guardianLinksCreated()).isZero();

        assertThatThrownBy(() -> rosterImportService.importCsv(adminB, classA1.getId(), csv))
                .isInstanceOf(BizException.class)
                .extracting(ex -> ((BizException) ex).getCode())
                .isEqualTo("CROSS_INSTITUTION_DENIED");

        // 单文档向量索引增量清理：上传第二份教材，给第一份生成测验；跨机构删文档被拦截；删第一份后第二份索引完好且无需全库重建
        CoursewareService.CoursewareView cw2 = coursewareService.uploadPdf(
                teacherA1, "三角函数讲义", "trig.pdf", minimalPdf("Sine and cosine unit circle"), classA1.getId());
        quizService.generateForClassroom(teacherA1, classA1.getId(), cw.id(), "关联测验", 1);

        CoursewareService.IndexStatsView beforeStats = coursewareService.getIndexStats(teacherA1);
        int cw1Chunks = beforeStats.documents().stream()
                .filter(d -> d.coursewareId().equals(cw.id())).findFirst().orElseThrow().indexedChunkCount();
        int cw2Chunks = beforeStats.documents().stream()
                .filter(d -> d.coursewareId().equals(cw2.id())).findFirst().orElseThrow().indexedChunkCount();
        assertThat(cw1Chunks).isGreaterThan(0);
        assertThat(cw2Chunks).isGreaterThan(0);

        assertThatThrownBy(() -> coursewareService.deleteCourseware(adminB, cw.id()))
                .isInstanceOf(BizException.class)
                .extracting(ex -> ((BizException) ex).getCode())
                .isEqualTo("CROSS_INSTITUTION_DENIED");

        CoursewareService.CoursewareDeleteResult delRes = coursewareService.deleteCourseware(teacherA1, cw.id());
        assertThat(delRes.deletedIndexRecords()).isEqualTo(cw1Chunks);
        assertThat(delRes.deletedQuizzes()).isEqualTo(1);
        assertThat(delRes.deletedFile()).isTrue();
        assertThat(delRes.rebuildRequired()).isFalse();
        assertThat(delRes.remainingInstitutionChunks()).isEqualTo(cw2Chunks);
        assertThat(coursewareService.listPageBoxes(teacherA1, cw2.id(), classA1.getId(), null)).isNotEmpty();
    }

    private byte[] minimalPdf(String line) throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(60, 700);
                cs.showText(line);
                cs.endText();
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    private InstitutionEntity createInstitution(String code, String name) {
        InstitutionEntity inst = new InstitutionEntity();
        inst.setCode(code);
        inst.setName(name);
        inst.setDefaultChildDailyMinutes(90);
        inst.setDefaultCurfewStart("22:00");
        inst.setDefaultCurfewEnd("07:00");
        inst.setCreditBalanceCents(100_000L);
        inst.setStatus("ACTIVE");
        institutionMapper.insert(inst);
        return inst;
    }

    private AuthUser createUser(Long instId, String username, RoleType role, AudienceType audienceType) {
        UserEntity user = new UserEntity();
        user.setInstitutionId(instId);
        user.setUsername(username);
        user.setPasswordHash(PasswordHashUtil.hash("pass1234"));
        user.setDisplayName(username);
        user.setRole(role.name());
        user.setAudienceType(audienceType.name());
        user.setStatus("ACTIVE");
        userMapper.insert(user);
        return user.toAuthUser();
    }
}
