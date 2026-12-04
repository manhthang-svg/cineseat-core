package com.manhthang.cineseat.service;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Service;
import com.manhthang.cineseat.dto.request.LoginRequest;
import com.manhthang.cineseat.dto.request.RegisterRequest;
import com.manhthang.cineseat.dto.response.TokenResponse;
import com.manhthang.cineseat.dto.response.UserResponse;

public interface AuthService {
    TokenResponse login(LoginRequest loginRequest, HttpServletResponse response);

    UserResponse register(RegisterRequest request);


    TokenResponse getNewRefreshToken(HttpServletRequest request,HttpServletResponse response);


    void logout(HttpServletRequest request, HttpServletResponse response);
}
