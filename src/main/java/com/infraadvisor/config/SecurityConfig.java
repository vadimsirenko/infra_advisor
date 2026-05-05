package com.infraadvisor.config;

import static org.springframework.security.config.Customizer.withDefaults;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, BasicAuthProperties props) throws Exception {
        http.csrf(csrf -> csrf.disable());

        if (!props.enabled()) {
            http.authorizeHttpRequests(auth -> auth.anyRequest().permitAll());
            return http.build();
        }

        http.httpBasic(withDefaults());
        http.authorizeHttpRequests(
                auth ->
                        auth.requestMatchers("/actuator/health", "/actuator/info")
                                .permitAll()
                                // Scrape Prometheus с теми же учётными данными, что и API (или отключите Basic Auth на стенде).
                                .requestMatchers("/actuator/prometheus")
                                .authenticated()
                                .anyRequest()
                                .authenticated());

        return http.build();
    }

    @Bean
    UserDetailsService userDetailsService(BasicAuthProperties props) {
        if (!props.enabled()) {
            // Не создаём пользователей, если защита выключена.
            return new InMemoryUserDetailsManager();
        }
        if (props.username() == null
                || props.username().isBlank()
                || props.password() == null
                || props.password().isBlank()) {
            throw new IllegalStateException(
                    "Включена Basic Auth (infra-advisor.security.basic.enabled=true), но не заданы username/password. "
                            + "Задайте infra-advisor.security.basic.username и infra-advisor.security.basic.password через env.");
        }

        PasswordEncoder encoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();
        String rawOrEncoded = props.password();
        String encoded = rawOrEncoded.startsWith("{") ? rawOrEncoded : "{noop}" + rawOrEncoded;

        return new InMemoryUserDetailsManager(
                User.withUsername(props.username()).password(encoded).roles("USER").build());
    }
}

