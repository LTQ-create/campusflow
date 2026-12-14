package com.campusflow.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RegistrationDTO {

    private Long id;
    private Long activityId;
    private String activityTitle;
    private String itemType;
    private String location;
    private String status;
    private String source;
    private LocalDateTime waitlistJoinedAt;
    private LocalDateTime promotedAt;
    private LocalDateTime cancelledAt;
    private LocalDateTime createdAt;
}
