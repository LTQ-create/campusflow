package com.campusflow.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.campusflow.dto.ActivityFormDTO;
import com.campusflow.dto.BlacklistFormDTO;
import com.campusflow.dto.Result;
import com.campusflow.entity.Activity;

public interface IActivityService extends IService<Activity> {

    Result queryActivityList(Integer current, Integer size, String itemType, String status);

    Result queryById(Long id);

    void saveActivity2Redis(Long id, Long expireSeconds);

    void warmUpAllPublished();

    Result createActivity(ActivityFormDTO form);

    Result updateActivity(Long id, ActivityFormDTO form);

    Result addBlacklist(Long activityId, BlacklistFormDTO form);

    Result removeBlacklist(Long activityId, Long userId);
}
