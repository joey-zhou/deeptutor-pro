package io.github.joeyzhou.deeptutor.academic;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.github.joeyzhou.deeptutor.common.DeepTutorProperties;
import io.github.joeyzhou.deeptutor.common.PasswordHashUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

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

    public DemoDataInitializer(
            DeepTutorProperties properties,
            InstitutionMapper institutionMapper,
            UserMapper userMapper,
            ClassroomMapper classroomMapper,
            ClassMemberMapper classMemberMapper,
            GuardianLinkMapper guardianLinkMapper) {
        this.properties = properties;
        this.institutionMapper = institutionMapper;
        this.userMapper = userMapper;
        this.classroomMapper = classroomMapper;
        this.classMemberMapper = classMemberMapper;
        this.guardianLinkMapper = guardianLinkMapper;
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

        log.info("Seeded demo institution '{}' with classroom invite code MATH26", DEMO_INSTITUTION_CODE);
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
