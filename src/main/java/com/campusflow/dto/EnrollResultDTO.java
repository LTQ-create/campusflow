package com.campusflow.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EnrollResultDTO {

    private Long registrationId;
    private Long activityId;
    private Long userId;
    private String status;
    private String message;
}
