package io.github.joeyzhou.deeptutor.academic;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.github.joeyzhou.deeptutor.common.DeepTutorProperties;
import io.github.joeyzhou.deeptutor.common.PasswordHashUtil;
import io.github.joeyzhou.deeptutor.courseware.CoursewareEntity;
import io.github.joeyzhou.deeptutor.courseware.CoursewareMapper;
import io.github.joeyzhou.deeptutor.courseware.CoursewareService;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

/**
 * 首次启动幂等注入演示机构与四层教务角色，方便本地 Docker Compose 开箱体验。
 */
@Component
public class DemoDataInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoDataInitializer.class);
    private static final String DEMO_INSTITUTION_CODE = "demo-academy";
    private static final String DEMO_PASSWORD = "demo1234";

    static final List<AuthService.DemoAccountHint> DEMO_ACCOUNT_HINTS = List.of(
            new AuthService.DemoAccountHint(DEMO_INSTITUTION_CODE, "teacher_lin", DEMO_PASSWORD,
                    "林老师", RoleType.INSTRUCTOR.name(), AudienceType.AUDIENCE_ADULT.name(),
                    "讲师：上传并下发班级教材，管理学习时长策略"),
            new AuthService.DemoAccountHint(DEMO_INSTITUTION_CODE, "student_chen", DEMO_PASSWORD,
                    "陈同学", RoleType.STUDENT.name(), AudienceType.AUDIENCE_ADULT.name(),
                    "成年学员：边看教材边提问，自动关联原文出处"),
            new AuthService.DemoAccountHint(DEMO_INSTITUTION_CODE, "student_xiaoming", DEMO_PASSWORD,
                    "小明同学", RoleType.STUDENT.name(), AudienceType.AUDIENCE_CHILD.name(),
                    "未成年学员：开启每日学习时长与夜间休息保护"),
            new AuthService.DemoAccountHint(DEMO_INSTITUTION_CODE, "parent_zhang", DEMO_PASSWORD,
                    "张家长", RoleType.GUARDIAN.name(), AudienceType.AUDIENCE_ADULT.name(),
                    "家长：查看已绑定学员的学情与时长状态"),
            new AuthService.DemoAccountHint(DEMO_INSTITUTION_CODE, "admin", DEMO_PASSWORD,
                    "教务管理员", RoleType.INSTITUTION_ADMIN.name(), AudienceType.AUDIENCE_ADULT.name(),
                    "机构管理员：管理全机构班级、账本与安全策略")
    );

    private final DeepTutorProperties properties;
    private final InstitutionMapper institutionMapper;
    private final UserMapper userMapper;
    private final ClassroomMapper classroomMapper;
    private final ClassMemberMapper classMemberMapper;
    private final GuardianLinkMapper guardianLinkMapper;
    private final CoursewareMapper coursewareMapper;
    private final CoursewareService coursewareService;

    public DemoDataInitializer(
            DeepTutorProperties properties,
            InstitutionMapper institutionMapper,
            UserMapper userMapper,
            ClassroomMapper classroomMapper,
            ClassMemberMapper classMemberMapper,
            GuardianLinkMapper guardianLinkMapper,
            CoursewareMapper coursewareMapper,
            CoursewareService coursewareService) {
        this.properties = properties;
        this.institutionMapper = institutionMapper;
        this.userMapper = userMapper;
        this.classroomMapper = classroomMapper;
        this.classMemberMapper = classMemberMapper;
        this.guardianLinkMapper = guardianLinkMapper;
        this.coursewareMapper = coursewareMapper;
        this.coursewareService = coursewareService;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!properties.getDemo().isSeedEnabled()) {
            return;
        }
        InstitutionEntity existing = institutionMapper.selectOne(new LambdaQueryWrapper<InstitutionEntity>()
                .eq(InstitutionEntity::getCode, DEMO_INSTITUTION_CODE));
        if (existing != null) {
            return;
        }

        InstitutionEntity inst = new InstitutionEntity();
        inst.setCode(DEMO_INSTITUTION_CODE);
        inst.setName("启航智慧学堂");
        inst.setDefaultChildDailyMinutes(properties.getSafety().getDefaultDailyMinutes());
        inst.setDefaultCurfewStart(properties.getSafety().getDefaultCurfewStart());
        inst.setDefaultCurfewEnd(properties.getSafety().getDefaultCurfewEnd());
        inst.setCreditBalanceCents(500_000L);
        inst.setStatus("ACTIVE");
        institutionMapper.insert(inst);

        String hash = PasswordHashUtil.hash(DEMO_PASSWORD);
        createUser(inst.getId(), "admin", hash, "教务管理员", RoleType.INSTITUTION_ADMIN, AudienceType.AUDIENCE_ADULT);
        UserEntity instructor = createUser(inst.getId(), "teacher_lin", hash, "林老师",
                RoleType.INSTRUCTOR, AudienceType.AUDIENCE_ADULT);
        UserEntity adultStudent = createUser(inst.getId(), "student_chen", hash, "陈同学",
                RoleType.STUDENT, AudienceType.AUDIENCE_ADULT);
        UserEntity childStudent = createUser(inst.getId(), "student_xiaoming", hash, "小明同学",
                RoleType.STUDENT, AudienceType.AUDIENCE_CHILD);
        UserEntity guardian = createUser(inst.getId(), "parent_zhang", hash, "张家长",
                RoleType.GUARDIAN, AudienceType.AUDIENCE_ADULT);

        ClassroomEntity classroom = new ClassroomEntity();
        classroom.setInstitutionId(inst.getId());
        classroom.setInstructorId(instructor.getId());
        classroom.setName("高一数学函数专题班");
        classroom.setSubject("数学");
        classroom.setInviteCode("MATH26");
        classroom.setStatus("ACTIVE");
        classroomMapper.insert(classroom);

        addMember(inst.getId(), classroom.getId(), instructor.getId(), RoleType.INSTRUCTOR);
        addMember(inst.getId(), classroom.getId(), adultStudent.getId(), RoleType.STUDENT);
        addMember(inst.getId(), classroom.getId(), childStudent.getId(), RoleType.STUDENT);

        GuardianLinkEntity link = new GuardianLinkEntity();
        link.setInstitutionId(inst.getId());
        link.setGuardianId(guardian.getId());
        link.setStudentId(childStudent.getId());
        link.setRelation("PARENT");
        guardianLinkMapper.insert(link);

        seedSampleCoursewareIfMissing(inst.getId(), instructor, classroom.getId());

        log.info("Seeded demo institution '{}' with classroom invite code MATH26", DEMO_INSTITUTION_CODE);
    }

    private void seedSampleCoursewareIfMissing(Long institutionId, UserEntity instructor, Long classroomId) {
        if (!properties.getDemo().isSeedSampleCourseware()) {
            return;
        }
        Long existingCount = coursewareMapper.selectCount(new LambdaQueryWrapper<CoursewareEntity>()
                .eq(CoursewareEntity::getInstitutionId, institutionId));
        if (existingCount != null && existingCount > 0) {
            return;
        }
        try {
            // standalone-demo 使用 PDFBox 内置 Standard14Fonts 生成双页演示教材，兼顾纯 Apache-2.0 与零字体体积增量
            byte[] pdfBytes = buildSampleDemoPdf();
            coursewareService.uploadPdf(
                    instructor.toAuthUser(),
                    "二次函数与抛物线精讲（演示教材）",
                    "quadratic-functions-demo.pdf",
                    pdfBytes,
                    classroomId);
            log.info("Seeded standalone demo sample courseware for classroom {}", classroomId);
        } catch (IOException ex) {
            log.warn("Failed to generate standalone demo sample PDF: {}", ex.getMessage());
        }
    }

    private byte[] buildSampleDemoPdf() throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDType1Font bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
            PDType1Font regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA);

            PDPage p1 = new PDPage(PDRectangle.A4);
            doc.addPage(p1);
            try (PDPageContentStream cs = new PDPageContentStream(doc, p1)) {
                writePdfLine(cs, bold, 18, 60, 760, "Chapter 1 Quadratic Functions");
                writePdfLine(cs, regular, 12, 60, 700, "A quadratic equation has the standard form ax^2 + bx + c = 0.");
                writePdfLine(cs, regular, 12, 60, 680, "The discriminant delta = b^2 - 4ac determines the number of real roots.");
                writePdfLine(cs, regular, 12, 60, 560, "Example 1: Solve x^2 - 5x + 6 = 0 by factoring into two linear terms.");
            }

            PDPage p2 = new PDPage(PDRectangle.A4);
            doc.addPage(p2);
            try (PDPageContentStream cs = new PDPageContentStream(doc, p2)) {
                writePdfLine(cs, bold, 18, 60, 760, "Chapter 2 Parabola Vertex Form");
                writePdfLine(cs, regular, 12, 60, 640, "For y = a(x - h)^2 + k, the parabola vertex is located at (h, k).");
                writePdfLine(cs, regular, 12, 60, 620, "The vertical axis of symmetry passes through x = -b / (2a).");
                writePdfLine(cs, regular, 12, 60, 540, "Example 2: For y = x^2 - 4x + 3, find the vertex and axis of symmetry.");
            }

            doc.save(out);
            return out.toByteArray();
        }
    }

    private void writePdfLine(PDPageContentStream cs, PDType1Font font, float size, float x, float y, String text)
            throws IOException {
        cs.beginText();
        cs.setFont(font, size);
        cs.newLineAtOffset(x, y);
        cs.showText(text);
        cs.endText();
    }

    private UserEntity createUser(
            Long institutionId,
            String username,
            String passwordHash,
            String displayName,
            RoleType role,
            AudienceType audienceType) {
        UserEntity user = new UserEntity();
        user.setInstitutionId(institutionId);
        user.setUsername(username);
        user.setPasswordHash(passwordHash);
        user.setDisplayName(displayName);
        user.setRole(role.name());
        user.setAudienceType(audienceType.name());
        user.setStatus("ACTIVE");
        userMapper.insert(user);
        return user;
    }

    private void addMember(Long institutionId, Long classroomId, Long userId, RoleType role) {
        ClassMemberEntity member = new ClassMemberEntity();
        member.setInstitutionId(institutionId);
        member.setClassroomId(classroomId);
        member.setUserId(userId);
        member.setMemberRole(role.name());
        classMemberMapper.insert(member);
    }
}
