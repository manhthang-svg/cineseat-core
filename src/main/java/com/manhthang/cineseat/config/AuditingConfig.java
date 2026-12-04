package com.manhthang.cineseat.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.domain.AuditorAware;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import com.manhthang.cineseat.entity.Users;
import com.manhthang.cineseat.security.user.CustomUserDetails;

import java.util.Optional;

import com.manhthang.cineseat.utils.SecurityUtils;

/**
 * Cấu hình JPA Auditing.
 *
 * <p>Bật tính năng tự động điền {@code @CreatedBy} và {@code @LastModifiedBy}
 * trên {@code AbstractEntity} bằng cách cung cấp một {@link AuditorAware} bean
 * đọc user đang đăng nhập từ {@link SecurityUtils}.</p>
 */
@Configuration
@EnableJpaAuditing(auditorAwareRef = "auditorAware")
public class AuditingConfig {

    /**
     * Trả về {@link Users} entity của người dùng đang thực hiện request.
     */
    @Bean
    public AuditorAware<Users> auditorAware() {
        return SecurityUtils::getCurrentUser;
    }
}
