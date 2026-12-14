package com.campusflow.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WaitlistResultDTO {

    private Long registrationId;
    private Long activityId;
    private Long userId;
    private Long rank;
    private Long totalWaitlist;
    private String status;
    private String message;
}
