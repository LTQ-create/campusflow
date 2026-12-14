package com.campusflow.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 登录用户脱敏上下文 DTO（存入 Redis Hash 与 ThreadLocal UserHolder）
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserDTO {

    private Long id;
    private String username;
    private String realName;
    private String role;
    private String college;
    private Integer status;

    public boolean isAdminOrTeacher() {
        return "ADMIN".equalsIgnoreCase(role) || "TEACHER".equalsIgnoreCase(role);
    }
}
