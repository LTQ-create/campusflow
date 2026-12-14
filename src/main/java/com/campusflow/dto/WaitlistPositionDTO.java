package com.campusflow.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WaitlistPositionDTO {

    private Long activityId;
    private Long userId;
    private boolean inWaitlist;
    private Long rank;
    private Long totalWaitlist;
}
