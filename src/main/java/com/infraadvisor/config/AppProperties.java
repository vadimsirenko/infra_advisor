package com.infraadvisor.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "infra-advisor")
public record AppProperties(
        String promUrl,
        String keycloakUrl,
        String keycloakAuthRealm,
        String keycloakClientId,
        String keycloakUsername,
        String keycloakPassword,
        String keycloakGrantType,
        String keycloakClientSecret,
        Integer nodeExporterPort) {}
