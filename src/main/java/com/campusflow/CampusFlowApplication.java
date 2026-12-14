package com.campusflow;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * CampusFlow 启动入口（遵循黑马点评工程结构规范）
 */
@MapperScan("com.campusflow.mapper")
@EnableAspectJAutoProxy(exposeProxy = true)
@EnableScheduling
@SpringBootApplication
public class CampusFlowApplication {

    public static void main(String[] args) {
        SpringApplication.run(CampusFlowApplication.class, args);
    }
}
