package io.github.joeyzhou.deeptutor.common;

import cn.dev33.satoken.interceptor.SaInterceptor;
import cn.dev33.satoken.stp.StpInterface;
import cn.dev33.satoken.stp.StpUtil;
import io.github.joeyzhou.deeptutor.academic.UserEntity;
import io.github.joeyzhou.deeptutor.academic.UserMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.time.Clock;
import java.util.Collections;
import java.util.List;

@Configuration
public class WebAndSaTokenConfig implements WebMvcConfigurer {

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // 放行 CORS 预检请求，其余 /api/** 均须通过 Sa-Token 登录校验
        registry.addInterceptor(new SaInterceptor(handler -> StpUtil.checkLogin()) {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
                    throws Exception {
                if (HttpMethod.OPTIONS.matches(request.getMethod())) {
                    return true;
                }
                return super.preHandle(request, response, handler);
            }
        }).addPathPatterns("/api/**")
                .excludePathPatterns(
                        "/api/auth/login",
                        "/api/auth/demo-accounts",
                        "/api/health",
                        "/api/miniapp/auth/code-login",
                        "/api/billing/wechat/notify"
                );
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOriginPatterns("*")
                .allowedMethods("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS")
                .allowedHeaders("*")
                .allowCredentials(true)
                .maxAge(3600);
    }

    @Bean
    public StpInterface stpInterface(UserMapper userMapper) {
        return new StpInterface() {
            @Override
            public List<String> getPermissionList(Object loginId, String loginType) {
                return Collections.emptyList();
            }

            @Override
            public List<String> getRoleList(Object loginId, String loginType) {
                UserEntity user = userMapper.selectById(Long.parseLong(String.valueOf(loginId)));
                return user == null ? Collections.emptyList() : List.of(user.getRole());
            }
        };
    }

    @Bean
    public Clock systemClock() {
        return Clock.systemDefaultZone();
    }
}
