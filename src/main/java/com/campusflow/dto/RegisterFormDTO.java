package com.campusflow.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class RegisterFormDTO {

    @NotBlank(message = "用户名不能为空")
    @Size(min = 3, max = 64, message = "用户名长度须在 3-64 字符之间")
    private String username;

    @NotBlank(message = "密码不能为空")
    @Size(min = 6, max = 64, message = "密码长度须在 6-64 字符之间")
    private String password;

    @NotBlank(message = "真实姓名不能为空")
    private String realName;

    private String role = "STUDENT";

    private String college = "CS";
}
