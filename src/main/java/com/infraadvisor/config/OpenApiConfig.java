package com.infraadvisor.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI infraAdvisorOpenApi() {
        return new OpenAPI()
                .info(
                        new Info()
                                .title("InfraAdvisor API")
                                .version("1.0")
                                .description(
                                        "InfraAdvisor — «советник» по инфраструктуре: каталог метрик, объекты, "
                                                + "анализ и рекомендации. Swagger UI: `/swagger-ui/index.html`, OpenAPI: `/v3/api-docs`."));
    }
}
