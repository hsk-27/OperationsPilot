package com.operationspilot.common.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI operationsPilotOpenAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("OperationsPilot API")
                        .description("Unified Multi-Vendor Commerce, Warehouse Inventory & AI-Assisted Accounts Payable Platform")
                        .version("1.0.0")
                        .contact(new Contact().name("OperationsPilot Engineering").email("engineering@operationspilot.io")))
                .addSecurityItem(new SecurityRequirement().addList("bearerAuth"))
                .components(new Components()
                        .addSecuritySchemes("bearerAuth", new SecurityScheme()
                                .name("bearerAuth")
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")));
    }
}
