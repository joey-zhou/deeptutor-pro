package io.github.joeyzhou.deeptutor.academic;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.github.joeyzhou.deeptutor.common.BizException;
import io.github.joeyzhou.deeptutor.common.DeepTutorProperties;
import io.github.joeyzhou.deeptutor.common.PasswordHashUtil;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class AuthService {

    private final InstitutionMapper institutionMapper;
    private final UserMapper userMapper;
    private final AcademicAccessGuard accessGuard;
    private final DeepTutorProperties properties;

    public AuthService(
            InstitutionMapper institutionMapper,
            UserMapper userMapper,
            AcademicAccessGuard accessGuard,
            DeepTutorProperties properties) {
        this.institutionMapper = institutionMapper;
        this.userMapper = userMapper;
        this.accessGuard = accessGuard;
        this.properties = properties;
    }

    public LoginResult login(String institutionCode, String username, String password) {
        InstitutionEntity institution = institutionMapper.selectOne(new LambdaQueryWrapper<InstitutionEntity>()
                .eq(InstitutionEntity::getCode, institutionCode.trim()));
        if (institution == null || !"ACTIVE".equals(institution.getStatus())) {
            throw BizException.unauthorized("INVALID_CREDENTIALS", "机构编码或账号密码错误");
        }
        UserEntity user = userMapper.selectOne(new LambdaQueryWrapper<UserEntity>()
                .eq(UserEntity::getInstitutionId, institution.getId())
                .eq(UserEntity::getUsername, username.trim()));
        if (user == null || !"ACTIVE".equals(user.getStatus())
                || !PasswordHashUtil.matches(password, user.getPasswordHash())) {
            throw BizException.unauthorized("INVALID_CREDENTIALS", "机构编码或账号密码错误");
        }
        StpUtil.login(user.getId());
        String token = StpUtil.getTokenValue();
        return new LoginResult(token, user.toAuthUser(), institution.getCode(), institution.getName());
    }

    public LoginResult currentProfile() {
        AuthUser user = accessGuard.currentUser();
        InstitutionEntity institution = institutionMapper.selectById(user.institutionId());
        String code = institution == null ? "" : institution.getCode();
        String name = institution == null ? "" : institution.getName();
        return new LoginResult(StpUtil.getTokenValue(), user, code, name);
    }

    public void logout() {
        if (StpUtil.isLogin()) {
            StpUtil.logout();
        }
    }

    public List<DemoAccountHint> demoAccounts() {
        if (!properties.getDemo().isSeedEnabled()) {
            return List.of();
        }
        return DemoDataInitializer.DEMO_ACCOUNT_HINTS;
    }

    public record LoginResult(
            String token,
            AuthUser user,
            String institutionCode,
            String institutionName) {
    }

    public record DemoAccountHint(
            String institutionCode,
            String username,
            String password,
            String displayName,
            String role,
            String audienceType,
            String description) {
    }
}
