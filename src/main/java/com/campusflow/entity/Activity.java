package com.campusflow.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;

import java.io.Serializable;
import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("cf_activity")
public class Activity implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;
    private String title;
    private String description;
    private String itemType;
    private String location;
    private Integer totalStock;
    private Integer remainingStock;
    private Integer waitlistEnabled;
    private Integer waitlistCapacity;
    private String allowedRole;
    private String allowedCollege;
    private Integer hotFlag;
    private String status;
    private LocalDateTime enrollStartTime;
    private LocalDateTime enrollEndTime;
    private LocalDateTime eventStartTime;
    private LocalDateTime eventEndTime;
    @Version
    private Integer version;
    private Long createdBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
