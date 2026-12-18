package io.github.joeyzhou.deeptutor.academic;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.github.joeyzhou.deeptutor.common.BizException;
import io.github.joeyzhou.deeptutor.common.PasswordHashUtil;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 机构级教务花名册 CSV 批量导入服务：
 * 支持中英双语表头与 UTF-8 BOM，一次完成本机构学员建档、自动入班与家长关联，严禁跨机构或覆写非学员角色。
 */
@Service
public class RosterImportService {

    private static final int MAX_IMPORT_ROWS = 500;
    private static final String DEFAULT_INITIAL_PASSWORD = "demo1234";
    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[a-zA-Z0-9._-]{2,64}$");

    public static final String CSV_TEMPLATE = "\uFEFF"
            + "username,display_name,audience_type,password,guardian_username,guardian_name\r\n"
            + "stu_wang,王小明,CHILD,demo1234,parent_wang,王家长\r\n"
            + "stu_li,李思雨,ADULT,demo1234,,\r\n";

    private final AcademicAccessGuard accessGuard;
    private final UserMapper userMapper;
    private final ClassMemberMapper classMemberMapper;
    private final GuardianLinkMapper guardianLinkMapper;

    public RosterImportService(
            AcademicAccessGuard accessGuard,
            UserMapper userMapper,
            ClassMemberMapper classMemberMapper,
            GuardianLinkMapper guardianLinkMapper) {
        this.accessGuard = accessGuard;
        this.userMapper = userMapper;
        this.classMemberMapper = classMemberMapper;
        this.guardianLinkMapper = guardianLinkMapper;
    }

    @Transactional
    public RosterImportSummary importCsv(AuthUser actor, Long classroomId, String rawCsv) {
        ClassroomEntity classroom = accessGuard.requireClassroomManageAccess(actor, classroomId);
        if (rawCsv == null || rawCsv.isBlank()) {
            throw BizException.badRequest("CSV_EMPTY", "请提供包含表头与学员数据的 CSV 内容");
        }
        String cleaned = rawCsv.startsWith("\uFEFF") ? rawCsv.substring(1) : rawCsv;
        List<List<String>> rows = parseCsvRows(cleaned);
        if (rows.size() < 2) {
            throw BizException.badRequest("CSV_NO_DATA", "CSV 至少需要包含表头和 1 行学员记录");
        }
        if (rows.size() - 1 > MAX_IMPORT_ROWS) {
            throw BizException.badRequest("CSV_TOO_LARGE", "单次最多导入 " + MAX_IMPORT_ROWS + " 名学员");
        }

        ColumnMapping cols = resolveColumns(rows.getFirst());
        if (cols.usernameIdx < 0) {
            throw BizException.badRequest("CSV_MISSING_USERNAME", "表头缺少必填列 username（或 账号 / 学号）");
        }

        int createdStudents = 0;
        int reusedStudents = 0;
        int enrolledCount = 0;
        int guardianLinksCreated = 0;
        List<SkippedRow> skipped = new ArrayList<>();

        for (int i = 1; i < rows.size(); i++) {
            int lineNo = i + 1;
            List<String> row = rows.get(i);
            String username = cell(row, cols.usernameIdx);
            if (username.isBlank()) {
                skipped.add(new SkippedRow(lineNo, "", "学员账号为空"));
                continue;
            }
            if (!USERNAME_PATTERN.matcher(username).matches()) {
                skipped.add(new SkippedRow(lineNo, username, "账号仅支持 2-64 位字母、数字、点、下划线或短横线"));
                continue;
            }
            String displayName = cell(row, cols.displayNameIdx);
            if (displayName.isBlank()) {
                displayName = username;
            }
            AudienceType audience = parseAudience(cell(row, cols.audienceIdx));
            String rawPassword = cell(row, cols.passwordIdx);
            String password = rawPassword.length() >= 4 ? rawPassword : DEFAULT_INITIAL_PASSWORD;

            UserEntity student = findByUsername(actor.institutionId(), username);
            if (student == null) {
                student = new UserEntity();
                student.setInstitutionId(actor.institutionId());
                student.setUsername(username);
                student.setDisplayName(displayName);
                student.setPasswordHash(PasswordHashUtil.hash(password));
                student.setRole(RoleType.STUDENT.name());
                student.setAudienceType(audience.name());
                student.setStatus("ACTIVE");
                userMapper.insert(student);
                createdStudents++;
            } else if (!RoleType.STUDENT.name().equals(student.getRole())) {
                skipped.add(new SkippedRow(lineNo, username, "账号已存在且非学员角色，已跳过"));
                continue;
            } else {
                reusedStudents++;
            }

            if (enrollStudentIdempotent(actor.institutionId(), classroom.getId(), student.getId())) {
                enrolledCount++;
            }

            String guardianUsername = cell(row, cols.guardianUsernameIdx);
            if (!guardianUsername.isBlank()) {
                if (!USERNAME_PATTERN.matcher(guardianUsername).matches()) {
                    skipped.add(new SkippedRow(lineNo, guardianUsername, "学员已入班，但家长账号格式无效未绑定"));
                    continue;
                }
                String guardianName = cell(row, cols.guardianNameIdx);
                if (guardianName.isBlank()) {
                    guardianName = guardianUsername;
                }
                UserEntity guardian = findByUsername(actor.institutionId(), guardianUsername);
                if (guardian == null) {
                    guardian = new UserEntity();
                    guardian.setInstitutionId(actor.institutionId());
                    guardian.setUsername(guardianUsername);
                    guardian.setDisplayName(guardianName);
                    guardian.setPasswordHash(PasswordHashUtil.hash(password));
                    guardian.setRole(RoleType.GUARDIAN.name());
                    guardian.setAudienceType(AudienceType.AUDIENCE_ADULT.name());
                    guardian.setStatus("ACTIVE");
                    userMapper.insert(guardian);
                } else if (!RoleType.GUARDIAN.name().equals(guardian.getRole())) {
                    skipped.add(new SkippedRow(lineNo, guardianUsername, "学员已入班，但家长账号已被非家长角色占用"));
                    continue;
                }
                if (linkGuardianIdempotent(actor.institutionId(), guardian.getId(), student.getId())) {
                    guardianLinksCreated++;
                }
            }
        }

        return new RosterImportSummary(
                classroom.getId(),
                classroom.getName(),
                rows.size() - 1,
                createdStudents,
                reusedStudents,
                enrolledCount,
                guardianLinksCreated,
                skipped
        );
    }

    private UserEntity findByUsername(Long institutionId, String username) {
        return userMapper.selectOne(new LambdaQueryWrapper<UserEntity>()
                .eq(UserEntity::getInstitutionId, institutionId)
                .eq(UserEntity::getUsername, username));
    }

    private boolean enrollStudentIdempotent(Long institutionId, Long classroomId, Long studentId) {
        if (accessGuard.isClassroomMember(institutionId, classroomId, studentId)) {
            return false;
        }
        ClassMemberEntity member = new ClassMemberEntity();
        member.setInstitutionId(institutionId);
        member.setClassroomId(classroomId);
        member.setUserId(studentId);
        member.setMemberRole(RoleType.STUDENT.name());
        classMemberMapper.insert(member);
        return true;
    }

    private boolean linkGuardianIdempotent(Long institutionId, Long guardianId, Long studentId) {
        Long exists = guardianLinkMapper.selectCount(new LambdaQueryWrapper<GuardianLinkEntity>()
                .eq(GuardianLinkEntity::getInstitutionId, institutionId)
                .eq(GuardianLinkEntity::getGuardianId, guardianId)
                .eq(GuardianLinkEntity::getStudentId, studentId));
        if (exists != null && exists > 0) {
            return false;
        }
        GuardianLinkEntity link = new GuardianLinkEntity();
        link.setInstitutionId(institutionId);
        link.setGuardianId(guardianId);
        link.setStudentId(studentId);
        link.setRelation("PARENT");
        guardianLinkMapper.insert(link);
        return true;
    }

    private static AudienceType parseAudience(String raw) {
        String norm = raw == null ? "" : raw.strip().toUpperCase(Locale.ROOT);
        if ("CHILD".equals(norm) || "AUDIENCE_CHILD".equals(norm) || "MINOR".equals(norm)
                || "未成年".equals(norm) || "儿童".equals(norm) || "是".equals(norm)) {
            return AudienceType.AUDIENCE_CHILD;
        }
        return AudienceType.AUDIENCE_ADULT;
    }

    private static String cell(List<String> row, int idx) {
        if (idx < 0 || idx >= row.size()) {
            return "";
        }
        return row.get(idx).strip();
    }

    private static ColumnMapping resolveColumns(List<String> header) {
        Map<String, Integer> map = new HashMap<>();
        for (int i = 0; i < header.size(); i++) {
            String key = header.get(i).strip().toLowerCase(Locale.ROOT).replace(" ", "_");
            map.putIfAbsent(key, i);
        }
        int usernameIdx = firstIndex(map, "username", "student_username", "账号", "学员账号", "学号");
        int displayNameIdx = firstIndex(map, "display_name", "name", "student_name", "姓名", "学员姓名");
        int audienceIdx = firstIndex(map, "audience_type", "audience", "人群类型", "是否未成年");
        int passwordIdx = firstIndex(map, "password", "initial_password", "初始密码", "密码");
        int guardianUserIdx = firstIndex(map, "guardian_username", "parent_username", "家长账号");
        int guardianNameIdx = firstIndex(map, "guardian_name", "parent_name", "家长姓名");
        return new ColumnMapping(usernameIdx, displayNameIdx, audienceIdx, passwordIdx, guardianUserIdx, guardianNameIdx);
    }

    private static int firstIndex(Map<String, Integer> map, String... aliases) {
        for (String alias : aliases) {
            Integer idx = map.get(alias);
            if (idx != null) {
                return idx;
            }
        }
        return -1;
    }

    /**
     * 轻量 RFC-4180 CSV 解析器：支持引号包裹含逗号单元格与双引号转义，跳过全空白行。
     */
    static List<List<String>> parseCsvRows(String csv) {
        List<List<String>> rows = new ArrayList<>();
        List<String> currentRow = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean inQuotes = false;

        for (int i = 0; i < csv.length(); i++) {
            char c = csv.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < csv.length() && csv.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    field.append(c);
                }
                continue;
            }
            if (c == '"') {
                inQuotes = true;
            } else if (c == ',') {
                currentRow.add(field.toString());
                field.setLength(0);
            } else if (c == '\r' || c == '\n') {
                if (c == '\r' && i + 1 < csv.length() && csv.charAt(i + 1) == '\n') {
                    i++;
                }
                currentRow.add(field.toString());
                field.setLength(0);
                if (!isBlankRow(currentRow)) {
                    rows.add(currentRow);
                }
                currentRow = new ArrayList<>();
            } else {
                field.append(c);
            }
        }
        if (!field.isEmpty() || !currentRow.isEmpty()) {
            currentRow.add(field.toString());
            if (!isBlankRow(currentRow)) {
                rows.add(currentRow);
            }
        }
        return rows;
    }

    private static boolean isBlankRow(List<String> row) {
        for (String s : row) {
            if (!s.isBlank()) {
                return false;
            }
        }
        return true;
    }

    private record ColumnMapping(
            int usernameIdx,
            int displayNameIdx,
            int audienceIdx,
            int passwordIdx,
            int guardianUsernameIdx,
            int guardianNameIdx) {
    }

    public record SkippedRow(int lineNo, String identifier, String reason) {
    }

    public record RosterImportSummary(
            Long classroomId,
            String classroomName,
            int totalRows,
            int createdStudents,
            int reusedStudents,
            int enrolledCount,
            int guardianLinksCreated,
            List<SkippedRow> skippedRows) {
    }
}
