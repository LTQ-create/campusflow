package com.campusflow.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.campusflow.dto.Result;
import com.campusflow.entity.Registration;

public interface IRegistrationService extends IService<Registration> {

    Result enroll(Long activityId);

    Result joinWaitlist(Long activityId);

    Result leaveWaitlist(Long activityId);

    Result cancelEnrollment(Long activityId);

    Result queryWaitlistPosition(Long activityId);

    Result queryMyRegistrations();

    Result queryStateLogs(Long registrationId);
}
