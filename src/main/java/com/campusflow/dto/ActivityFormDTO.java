package com.campusflow.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.time.LocalDateTime;

@Data
public class ActivityFormDTO {

    @NotBlank(message = "活动标题不能为空")
    private String title;

    private String description;

    private String itemType = "ACTIVITY";

    @NotBlank(message = "活动地点不能为空")
    private String location;

    @NotNull(message = "总名额不能为空")
    @Min(value = 1, message = "总名额至少为 1")
    private Integer totalStock;

    private Integer waitlistEnabled = 1;

    private Integer waitlistCapacity = 200;

    private String allowedRole = "ALL";

    private String allowedCollege = "ALL";

    private Integer hotFlag = 0;

    private String status = "PUBLISHED";

    @NotNull(message = "报名开始时间不能为空")
    private LocalDateTime enrollStartTime;

    @NotNull(message = "报名结束时间不能为空")
    private LocalDateTime enrollEndTime;

    @NotNull(message = "活动开始时间不能为空")
    private LocalDateTime eventStartTime;

    @NotNull(message = "活动结束时间不能为空")
    private LocalDateTime eventEndTime;
}
