package com.manhthang.cineseat.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.manhthang.cineseat.dto.request.LoginRequest;
import com.manhthang.cineseat.dto.request.RegisterRequest;
import com.manhthang.cineseat.dto.response.ApiResponse;
import com.manhthang.cineseat.dto.response.TokenResponse;
import com.manhthang.cineseat.dto.response.UserResponse;
import com.manhthang.cineseat.service.AuthService;

import java.util.Map;

import static com.manhthang.cineseat.config.OpenApiConfig.BEARER_AUTH_SCHEME;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
@Tag(name = "Authentication", description = "Authentication and token lifecycle APIs")
public class AuthController {
    private final AuthService authService;

    @Operation(summary = "Obtain a CSRF token for cookie-authenticated operations")
    @GetMapping("/csrf")
    public ApiResponse<Map<String, String>> csrf(CsrfToken token) {
        return ApiResponse.success(Map.of(
                "headerName", token.getHeaderName(),
                "token", token.getToken()));
    }

    @Operation(summary = "Login")
    @PostMapping("/login")
    public ApiResponse<TokenResponse> login(@RequestBody @Valid LoginRequest request,
                                            HttpServletResponse response) {
        return ApiResponse.success(authService.login(request, response));
    }

    @Operation(summary = "Register")
    @PostMapping("/register")
    public ResponseEntity<ApiResponse<UserResponse>> register(
            @RequestBody @Valid RegisterRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(authService.register(request)));
    }

    @Operation(summary = "Refresh access token")
    @PostMapping("/refresh-token")
    public ApiResponse<TokenResponse> refreshToken(HttpServletRequest request,
                                                   HttpServletResponse response) {
        return ApiResponse.success(authService.getNewRefreshToken(request, response));
    }

    @Operation(summary = "Logout", security = @SecurityRequirement(name = BEARER_AUTH_SCHEME))
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        authService.logout(request, response);
        return ResponseEntity.noContent().build();
    }
}
