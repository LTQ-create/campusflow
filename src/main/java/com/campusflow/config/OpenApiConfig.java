package com.campusflow.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * SpringDoc OpenAPI 3 文档配置（黑马点评 authorization 请求头鉴权）
 */
@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI campusFlowOpenApi() {
        String schemeName = "authorization";
        return new OpenAPI()
                .info(new Info()
                        .title("CampusFlow 校园活动与资源预约平台 API")
                        .version("1.0.0")
                        .description("遵循黑马点评工程规范的高并发活动报名、ZSet+Stream候补递补与多级缓存防护平台"))
                .addSecurityItem(new SecurityRequirement().addList(schemeName))
                .components(new Components()
                        .addSecuritySchemes(schemeName, new SecurityScheme()
                                .name("authorization")
                                .type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.HEADER)
                                .description("登录返回的 UUID Token")));
    }
}
