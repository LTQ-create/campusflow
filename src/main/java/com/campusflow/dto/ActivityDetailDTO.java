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
public class ActivityDetailDTO {

    private Long id;
    private String title;
    private String description;
    private String itemType;
    private String location;
    private Integer totalStock;
    private Integer remainingStock;
    private Integer waitlistEnabled;
    private Integer waitlistCapacity;
    private Long waitlistCount;
    private String allowedRole;
    private String allowedCollege;
    private Integer hotFlag;
    private String status;
    private LocalDateTime enrollStartTime;
    private LocalDateTime enrollEndTime;
    private LocalDateTime eventStartTime;
    private LocalDateTime eventEndTime;
}
