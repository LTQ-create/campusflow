package com.campusflow.utils;

import com.campusflow.dto.Result;
import com.campusflow.dto.UserDTO;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;

/**
 * 第二层拦截器：校验登录态与管理员权限（黑马点评 LoginInterceptor 规范）
 */
public class LoginInterceptor implements HandlerInterceptor {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws IOException {
        if (HttpMethod.OPTIONS.matches(request.getMethod())) {
            return true;
        }

        UserDTO user = UserHolder.getUser();
        if (user == null) {
            writeError(response, 401, "未登录或登录已过期");
            return false;
        }

        if (user.getStatus() == null || user.getStatus() != 1) {
            writeError(response, 403, "账号已被禁用");
            return false;
        }

        String uri = request.getRequestURI();
        if (uri.startsWith("/admin/") && !user.isAdminOrTeacher()) {
            writeError(response, 403, "仅管理员或教师可执行该操作");
            return false;
        }

        return true;
    }

    private void writeError(HttpServletResponse response, int status, String msg) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(MAPPER.writeValueAsString(Result.fail(msg)));
    }
}
