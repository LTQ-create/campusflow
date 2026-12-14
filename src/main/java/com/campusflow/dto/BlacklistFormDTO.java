package com.campusflow.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class BlacklistFormDTO {

    @NotNull(message = "userId 不能为空")
    private Long userId;

    private String reason;
}
