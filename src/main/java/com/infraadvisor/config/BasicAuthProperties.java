package com.infraadvisor.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "infra-advisor.security.basic")
public record BasicAuthProperties(boolean enabled, String username, String password) {}

