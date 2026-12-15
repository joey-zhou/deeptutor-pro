package io.github.joeyzhou.deeptutor.academic;

import io.github.joeyzhou.deeptutor.common.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/login")
    public ApiResponse<AuthService.LoginResult> login(@Valid @RequestBody LoginRequest request) {
        return ApiResponse.ok(authService.login(request.institutionCode(), request.username(), request.password()));
    }

    @GetMapping("/me")
    public ApiResponse<AuthService.LoginResult> me() {
        return ApiResponse.ok(authService.currentProfile());
    }

    @PostMapping("/logout")
    public ApiResponse<Void> logout() {
        authService.logout();
        return ApiResponse.ok(null);
    }

    @GetMapping("/demo-accounts")
    public ApiResponse<List<AuthService.DemoAccountHint>> demoAccounts() {
        return ApiResponse.ok(authService.demoAccounts());
    }

    public record LoginRequest(
            @NotBlank(message = "机构编码不能为空") String institutionCode,
            @NotBlank(message = "用户名不能为空") String username,
            @NotBlank(message = "密码不能为空") String password) {
    }
}
