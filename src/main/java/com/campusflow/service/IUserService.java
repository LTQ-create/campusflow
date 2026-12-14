package com.campusflow.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.campusflow.dto.LoginFormDTO;
import com.campusflow.dto.RegisterFormDTO;
import com.campusflow.dto.Result;
import com.campusflow.entity.User;

public interface IUserService extends IService<User> {

    Result sendCode(String username);

    Result register(RegisterFormDTO form);

    Result login(LoginFormDTO form);

    Result logout(String token);

    Result me();
}
