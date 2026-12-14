package com.campusflow.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campusflow.entity.Registration;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

public interface RegistrationMapper extends BaseMapper<Registration> {

    @Select("SELECT COUNT(*) FROM (" +
            "  SELECT user_id FROM cf_registration " +
            "  WHERE activity_id = #{activityId} AND status = 'ENROLLED' " +
            "  GROUP BY user_id HAVING COUNT(*) > 1" +
            ") t")
    long countDuplicateEnrolledUsers(@Param("activityId") Long activityId);
}
