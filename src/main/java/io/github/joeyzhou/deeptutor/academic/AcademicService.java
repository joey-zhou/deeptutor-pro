package io.github.joeyzhou.deeptutor.academic;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.github.joeyzhou.deeptutor.common.BizException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class AcademicService {

    private static final String INVITE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final InstitutionMapper institutionMapper;
    private final UserMapper userMapper;
    private final ClassroomMapper classroomMapper;
    private final ClassMemberMapper classMemberMapper;
    private final GuardianLinkMapper guardianLinkMapper;
    private final AcademicAccessGuard accessGuard;

    public AcademicService(
            InstitutionMapper institutionMapper,
            UserMapper userMapper,
            ClassroomMapper classroomMapper,
            ClassMemberMapper classMemberMapper,
            GuardianLinkMapper guardianLinkMapper,
            AcademicAccessGuard accessGuard) {
        this.institutionMapper = institutionMapper;
        this.userMapper = userMapper;
        this.classroomMapper = classroomMapper;
        this.classMemberMapper = classMemberMapper;
        this.guardianLinkMapper = guardianLinkMapper;
        this.accessGuard = accessGuard;
    }

    public InstitutionEntity getInstitution(AuthUser actor) {
        InstitutionEntity institution = institutionMapper.selectById(actor.institutionId());
        if (institution == null) {
            throw BizException.notFound("INSTITUTION_NOT_FOUND", "机构不存在");
        }
        return institution;
    }

    @Transactional
    public ClassroomEntity createClassroom(AuthUser actor, String name, String subject) {
        accessGuard.requireInstructorOrAdmin(actor);
        ClassroomEntity classroom = new ClassroomEntity();
        classroom.setInstitutionId(actor.institutionId());
        classroom.setInstructorId(actor.userId());
        classroom.setName(name.trim());
        classroom.setSubject(subject == null || subject.isBlank() ? "综合" : subject.trim());
        classroom.setInviteCode(generateUniqueInviteCode());
        classroom.setStatus("ACTIVE");
        classroomMapper.insert(classroom);

        ClassMemberEntity instructorMember = new ClassMemberEntity();
        instructorMember.setInstitutionId(actor.institutionId());
        instructorMember.setClassroomId(classroom.getId());
        instructorMember.setUserId(actor.userId());
        instructorMember.setMemberRole(RoleType.INSTRUCTOR.name());
        classMemberMapper.insert(instructorMember);
        return classroom;
    }

    public List<ClassroomView> listClassrooms(AuthUser actor) {
        List<ClassroomEntity> classrooms;
        if (actor.role() == RoleType.INSTITUTION_ADMIN) {
            classrooms = classroomMapper.selectList(new LambdaQueryWrapper<ClassroomEntity>()
                    .eq(ClassroomEntity::getInstitutionId, actor.institutionId())
                    .orderByDesc(ClassroomEntity::getId));
        } else if (actor.role() == RoleType.INSTRUCTOR) {
            classrooms = classroomMapper.selectList(new LambdaQueryWrapper<ClassroomEntity>()
                    .eq(ClassroomEntity::getInstitutionId, actor.institutionId())
                    .eq(ClassroomEntity::getInstructorId, actor.userId())
                    .orderByDesc(ClassroomEntity::getId));
        } else if (actor.role() == RoleType.STUDENT) {
            List<Long> joinedIds = classMemberMapper.selectList(new LambdaQueryWrapper<ClassMemberEntity>()
                            .eq(ClassMemberEntity::getInstitutionId, actor.institutionId())
                            .eq(ClassMemberEntity::getUserId, actor.userId()))
                    .stream()
                    .map(ClassMemberEntity::getClassroomId)
                    .distinct()
                    .toList();
            classrooms = joinedIds.isEmpty() ? Collections.emptyList()
                    : classroomMapper.selectList(new LambdaQueryWrapper<ClassroomEntity>()
                            .eq(ClassroomEntity::getInstitutionId, actor.institutionId())
                            .in(ClassroomEntity::getId, joinedIds)
                            .orderByDesc(ClassroomEntity::getId));
        } else {
            List<Long> boundStudentIds = accessGuard.findBoundStudentIds(actor.institutionId(), actor.userId());
            if (boundStudentIds.isEmpty()) {
                return List.of();
            }
            List<Long> classIds = classMemberMapper.selectList(new LambdaQueryWrapper<ClassMemberEntity>()
                            .eq(ClassMemberEntity::getInstitutionId, actor.institutionId())
                            .in(ClassMemberEntity::getUserId, boundStudentIds))
                    .stream()
                    .map(ClassMemberEntity::getClassroomId)
                    .distinct()
                    .toList();
            classrooms = classIds.isEmpty() ? Collections.emptyList()
                    : classroomMapper.selectList(new LambdaQueryWrapper<ClassroomEntity>()
                            .eq(ClassroomEntity::getInstitutionId, actor.institutionId())
                            .in(ClassroomEntity::getId, classIds)
                            .orderByDesc(ClassroomEntity::getId));
        }

        if (classrooms.isEmpty()) {
            return List.of();
        }
        List<Long> instructorIds = classrooms.stream().map(ClassroomEntity::getInstructorId).distinct().toList();
        Map<Long, UserEntity> instructorMap = userMapper.selectByIds(instructorIds).stream()
                .collect(Collectors.toMap(UserEntity::getId, Function.identity()));
        return classrooms.stream().map(c -> {
            long studentCount = classMemberMapper.selectCount(new LambdaQueryWrapper<ClassMemberEntity>()
                    .eq(ClassMemberEntity::getInstitutionId, actor.institutionId())
                    .eq(ClassMemberEntity::getClassroomId, c.getId())
                    .eq(ClassMemberEntity::getMemberRole, RoleType.STUDENT.name()));
            UserEntity instructor = instructorMap.get(c.getInstructorId());
            String instructorName = instructor == null ? "" : instructor.getDisplayName();
            return new ClassroomView(
                    c.getId(),
                    c.getInstitutionId(),
                    c.getName(),
                    c.getSubject(),
                    c.getInviteCode(),
                    c.getInstructorId(),
                    instructorName,
                    studentCount
            );
        }).toList();
    }

    @Transactional
    public ClassroomEntity joinByInviteCode(AuthUser actor, String inviteCode) {
        if (actor.role() != RoleType.STUDENT) {
            throw BizException.forbidden("STUDENT_ONLY", "仅学员可通过邀请码加入班级");
        }
        ClassroomEntity classroom = classroomMapper.selectOne(new LambdaQueryWrapper<ClassroomEntity>()
                .eq(ClassroomEntity::getInviteCode, inviteCode.trim().toUpperCase()));
        if (classroom == null) {
            throw BizException.notFound("INVITE_CODE_NOT_FOUND", "班级邀请码无效");
        }
        // 严禁学员通过其他机构的邀请码跨租户入班
        accessGuard.requireInstitutionMatch(actor, classroom.getInstitutionId());
        if (!accessGuard.isClassroomMember(actor.institutionId(), classroom.getId(), actor.userId())) {
            ClassMemberEntity member = new ClassMemberEntity();
            member.setInstitutionId(actor.institutionId());
            member.setClassroomId(classroom.getId());
            member.setUserId(actor.userId());
            member.setMemberRole(RoleType.STUDENT.name());
            classMemberMapper.insert(member);
        }
        return classroom;
    }

    public List<MemberView> listClassroomMembers(AuthUser actor, Long classroomId) {
        accessGuard.requireClassroomAccess(actor, classroomId);
        List<ClassMemberEntity> members = classMemberMapper.selectList(new LambdaQueryWrapper<ClassMemberEntity>()
                .eq(ClassMemberEntity::getInstitutionId, actor.institutionId())
                .eq(ClassMemberEntity::getClassroomId, classroomId)
                .orderByAsc(ClassMemberEntity::getId));
        if (members.isEmpty()) {
            return List.of();
        }
        List<Long> userIds = members.stream().map(ClassMemberEntity::getUserId).distinct().toList();
        Map<Long, UserEntity> users = userMapper.selectByIds(userIds).stream()
                .collect(Collectors.toMap(UserEntity::getId, Function.identity()));
        return members.stream().map(m -> {
            UserEntity u = users.get(m.getUserId());
            return new MemberView(
                    m.getUserId(),
                    u == null ? "" : u.getUsername(),
                    u == null ? "" : u.getDisplayName(),
                    m.getMemberRole(),
                    u == null ? AudienceType.AUDIENCE_ADULT.name() : u.getAudienceType()
            );
        }).toList();
    }

    @Transactional
    public GuardianLinkEntity bindGuardian(AuthUser actor, Long guardianId, Long studentId, String relation) {
        accessGuard.requireInstructorOrAdmin(actor);
        AuthUser guardian = accessGuard.loadUser(guardianId);
        AuthUser student = accessGuard.loadUser(studentId);
        accessGuard.requireInstitutionMatch(actor, guardian.institutionId());
        accessGuard.requireInstitutionMatch(actor, student.institutionId());
        if (guardian.role() != RoleType.GUARDIAN || student.role() != RoleType.STUDENT) {
            throw BizException.badRequest("INVALID_GUARDIAN_BINDING", "必须绑定家长账号与学员账号");
        }
        GuardianLinkEntity existing = guardianLinkMapper.selectOne(new LambdaQueryWrapper<GuardianLinkEntity>()
                .eq(GuardianLinkEntity::getInstitutionId, actor.institutionId())
                .eq(GuardianLinkEntity::getGuardianId, guardianId)
                .eq(GuardianLinkEntity::getStudentId, studentId));
        if (existing != null) {
            return existing;
        }
        GuardianLinkEntity link = new GuardianLinkEntity();
        link.setInstitutionId(actor.institutionId());
        link.setGuardianId(guardianId);
        link.setStudentId(studentId);
        link.setRelation(relation == null || relation.isBlank() ? "PARENT" : relation.trim());
        guardianLinkMapper.insert(link);
        return link;
    }

    public List<MemberView> listStudentsVisibleToActor(AuthUser actor) {
        if (actor.role() == RoleType.GUARDIAN) {
            List<Long> boundIds = accessGuard.findBoundStudentIds(actor.institutionId(), actor.userId());
            if (boundIds.isEmpty()) {
                return List.of();
            }
            return userMapper.selectByIds(boundIds).stream()
                    .filter(u -> Objects.equals(u.getInstitutionId(), actor.institutionId()))
                    .map(u -> new MemberView(u.getId(), u.getUsername(), u.getDisplayName(), u.getRole(), u.getAudienceType()))
                    .toList();
        }
        accessGuard.requireInstructorOrAdmin(actor);
        return userMapper.selectList(new LambdaQueryWrapper<UserEntity>()
                        .eq(UserEntity::getInstitutionId, actor.institutionId())
                        .eq(UserEntity::getRole, RoleType.STUDENT.name())
                        .orderByAsc(UserEntity::getId))
                .stream()
                .map(u -> new MemberView(u.getId(), u.getUsername(), u.getDisplayName(), u.getRole(), u.getAudienceType()))
                .toList();
    }

    private String generateUniqueInviteCode() {
        for (int attempt = 0; attempt < 20; attempt++) {
            StringBuilder sb = new StringBuilder(6);
            for (int i = 0; i < 6; i++) {
                sb.append(INVITE_CHARS.charAt(RANDOM.nextInt(INVITE_CHARS.length())));
            }
            String candidate = sb.toString();
            Long exists = classroomMapper.selectCount(new LambdaQueryWrapper<ClassroomEntity>()
                    .eq(ClassroomEntity::getInviteCode, candidate));
            if (exists == null || exists == 0) {
                return candidate;
            }
        }
        throw new IllegalStateException("Failed to generate unique classroom invite code");
    }

    public record ClassroomView(
            Long id,
            Long institutionId,
            String name,
            String subject,
            String inviteCode,
            Long instructorId,
            String instructorName,
            long studentCount) {
    }

    public record MemberView(
            Long userId,
            String username,
            String displayName,
            String role,
            String audienceType) {
    }
}
