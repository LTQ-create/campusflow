package com.campusflow.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campusflow.entity.Activity;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

public interface ActivityMapper extends BaseMapper<Activity> {

    @Update("UPDATE cf_activity SET remaining_stock = remaining_stock - 1, version = version + 1 " +
            "WHERE id = #{activityId} AND remaining_stock > 0")
    int decrementStockIfAvailable(@Param("activityId") Long activityId);

    @Update("UPDATE cf_activity SET remaining_stock = remaining_stock + 1, version = version + 1 " +
            "WHERE id = #{activityId} AND remaining_stock < total_stock")
    int incrementStockIfUnderTotal(@Param("activityId") Long activityId);
}
