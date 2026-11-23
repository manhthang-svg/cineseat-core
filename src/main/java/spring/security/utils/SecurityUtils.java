package spring.security.utils;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import spring.security.entity.Users;
import spring.security.enums.ErrorCode;
import spring.security.exceptions.AppException;
import spring.security.security.user.CustomUserDetails;

import java.util.Optional;
@Component
public  class SecurityUtils {

    private SecurityUtils() {
    }

    /**
     * Lấy thông tin Users hiện tại từ SecurityContext (nếu có).
     */
    public static Optional<Users> getCurrentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();

        if (authentication == null
                || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof CustomUserDetails userDetails)) {
            return Optional.empty();
        }

        return Optional.ofNullable(userDetails.getUser());
    }

    /**
     * Lấy thông tin Users hiện tại hoặc ném ra AppException(ErrorCode.UNAUTHORIZED) nếu chưa đăng nhập.
     */
    public static Users getRequiredCurrentUser() {
        return getCurrentUser()
                .orElseThrow(() -> new AppException(ErrorCode.UNAUTHORIZED));
    }

    /**
     * Lấy ID của user hiện tại (nếu có).
     */
    public static Optional<Long> getCurrentUserId() {
        return getCurrentUser().map(Users::getId);
    }

    /**
     * Lấy ID của user hiện tại hoặc ném AppException(ErrorCode.UNAUTHORIZED) nếu chưa đăng nhập.
     */
    public static Long getRequiredCurrentUserId() {
        return getRequiredCurrentUser().getId();
    }
}
