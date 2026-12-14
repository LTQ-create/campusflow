package com.campusflow.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ConsistencyReportDTO {

    private Long activityId;
    private Integer totalStock;
    private Long redisStock;
    private Long redisPromoteQuota;
    private Long redisEnrolledCount;
    private Long redisWaitlistCount;
    private Integer mysqlRemainingStock;
    private Long mysqlEnrolledCount;
    private Long mysqlWaitlistedCount;
    private Long mysqlDuplicateEnrolledUsers;
    private boolean consistent;
    private String detail;
}
