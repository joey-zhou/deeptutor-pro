package io.github.joeyzhou.deeptutor.academic;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.github.joeyzhou.deeptutor.common.BizException;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;

/**
 * 四层教务数据权限守卫：在每个接口入口强制校验机构、班级、讲师与家长绑定边界。
 */
@Service
public class AcademicAccessGuard {

    private final UserMapper userMapper;
    private final ClassroomMapper classroomMapper;
    private final ClassMemberMapper classMemberMapper;
    private final GuardianLinkMapper guardianLinkMapper;

    public AcademicAccessGuard(
            UserMapper userMapper,
            ClassroomMapper classroomMapper,
            ClassMemberMapper classMemberMapper,
            GuardianLinkMapper guardianLinkMapper) {
        this.userMapper = userMapper;
        this.classroomMapper = classroomMapper;
        this.classMemberMapper = classMemberMapper;
        this.guardianLinkMapper = guardianLinkMapper;
    }

    public AuthUser currentUser() {
        long userId = StpUtil.getLoginIdAsLong();
        return loadUser(userId);
    }

    public AuthUser loadUser(Long userId) {
        UserEntity user = userMapper.selectById(userId);
        if (user == null || !"ACTIVE".equals(user.getStatus())) {
            throw BizException.unauthorized("ACCOUNT_UNAVAILABLE", "账号不存在或已停用");
        }
        return user.toAuthUser();
    }

    public void requireInstitutionMatch(AuthUser actor, Long targetInstitutionId) {
        if (!Objects.equals(actor.institutionId(), targetInstitutionId)) {
            throw BizException.forbidden("CROSS_INSTITUTION_DENIED", "禁止跨机构访问数据");
        }
    }

    public void requireInstructorOrAdmin(AuthUser actor) {
        if (!actor.isInstructorOrAdmin()) {
            throw BizException.forbidden("ROLE_DENIED", "仅机构管理员或讲师可执行此操作");
        }
    }

    public ClassroomEntity requireClassroomAccess(AuthUser actor, Long classroomId) {
        ClassroomEntity classroom = classroomMapper.selectById(classroomId);
        if (classroom == null) {
            throw BizException.notFound("CLASSROOM_NOT_FOUND", "班级不存在");
        }
        requireInstitutionMatch(actor, classroom.getInstitutionId());
        if (actor.role() == RoleType.INSTITUTION_ADMIN) {
            return classroom;
        }
        if (actor.role() == RoleType.INSTRUCTOR && Objects.equals(classroom.getInstructorId(), actor.userId())) {
            return classroom;
        }
        if (actor.role() == RoleType.GUARDIAN) {
            List<Long> boundStudentIds = findBoundStudentIds(actor.institutionId(), actor.userId());
            if (!boundStudentIds.isEmpty()) {
                Long matched = classMemberMapper.selectCount(new LambdaQueryWrapper<ClassMemberEntity>()
                        .eq(ClassMemberEntity::getInstitutionId, actor.institutionId())
                        .eq(ClassMemberEntity::getClassroomId, classroomId)
                        .in(ClassMemberEntity::getUserId, boundStudentIds));
                if (matched != null && matched > 0) {
                    return classroom;
                }
            }
            throw BizException.forbidden("CLASSROOM_ACCESS_DENIED", "无权查看该班级信息");
        }
        if (isClassroomMember(actor.institutionId(), classroomId, actor.userId())) {
            return classroom;
        }
        throw BizException.forbidden("CLASSROOM_ACCESS_DENIED", "未加入该班级，无权访问");
    }

    public ClassroomEntity requireClassroomManageAccess(AuthUser actor, Long classroomId) {
        requireInstructorOrAdmin(actor);
        ClassroomEntity classroom = classroomMapper.selectById(classroomId);
        if (classroom == null) {
            throw BizException.notFound("CLASSROOM_NOT_FOUND", "班级不存在");
        }
        requireInstitutionMatch(actor, classroom.getInstitutionId());
        if (actor.role() == RoleType.INSTRUCTOR && !Objects.equals(classroom.getInstructorId(), actor.userId())) {
            throw BizException.forbidden("CLASSROOM_MANAGE_DENIED", "仅授课讲师或机构管理员可管理该班级");
        }
        return classroom;
    }

    public AuthUser requireStudentDataAccess(AuthUser actor, Long targetStudentId) {
        AuthUser target = loadUser(targetStudentId);
        requireInstitutionMatch(actor, target.institutionId());
        if (actor.role() == RoleType.INSTITUTION_ADMIN || Objects.equals(actor.userId(), targetStudentId)) {
            return target;
        }
        if (actor.role() == RoleType.GUARDIAN) {
            Long linked = guardianLinkMapper.selectCount(new LambdaQueryWrapper<GuardianLinkEntity>()
                    .eq(GuardianLinkEntity::getInstitutionId, actor.institutionId())
                    .eq(GuardianLinkEntity::getGuardianId, actor.userId())
                    .eq(GuardianLinkEntity::getStudentId, targetStudentId));
            if (linked != null && linked > 0) {
                return target;
            }
            throw BizException.forbidden("GUARDIAN_ACCESS_DENIED", "仅可查看已绑定学员的数据");
        }
        if (actor.role() == RoleType.INSTRUCTOR) {
            List<Long> instructorClassIds = classroomMapper.selectList(new LambdaQueryWrapper<ClassroomEntity>()
                            .eq(ClassroomEntity::getInstitutionId, actor.institutionId())
                            .eq(ClassroomEntity::getInstructorId, actor.userId()))
                    .stream()
                    .map(ClassroomEntity::getId)
                    .toList();
            if (!instructorClassIds.isEmpty()) {
                Long enrolled = classMemberMapper.selectCount(new LambdaQueryWrapper<ClassMemberEntity>()
                        .eq(ClassMemberEntity::getInstitutionId, actor.institutionId())
                        .in(ClassMemberEntity::getClassroomId, instructorClassIds)
                        .eq(ClassMemberEntity::getUserId, targetStudentId));
                if (enrolled != null && enrolled > 0) {
                    return target;
                }
            }
            throw BizException.forbidden("INSTRUCTOR_STUDENT_DENIED", "仅可查看本人所授班级学员的数据");
        }
        throw BizException.forbidden("STUDENT_ACCESS_DENIED", "无权查看其他学员数据");
    }

    public boolean isClassroomMember(Long institutionId, Long classroomId, Long userId) {
        Long count = classMemberMapper.selectCount(new LambdaQueryWrapper<ClassMemberEntity>()
                .eq(ClassMemberEntity::getInstitutionId, institutionId)
                .eq(ClassMemberEntity::getClassroomId, classroomId)
                .eq(ClassMemberEntity::getUserId, userId));
        return count != null && count > 0;
    }

    public List<Long> findBoundStudentIds(Long institutionId, Long guardianId) {
        return guardianLinkMapper.selectList(new LambdaQueryWrapper<GuardianLinkEntity>()
                        .eq(GuardianLinkEntity::getInstitutionId, institutionId)
                        .eq(GuardianLinkEntity::getGuardianId, guardianId))
                .stream()
                .map(GuardianLinkEntity::getStudentId)
                .toList();
    }
}
