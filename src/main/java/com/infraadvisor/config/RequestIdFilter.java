package com.infraadvisor.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Простой корреляционный id для логов.
 *
 * <p>Зачем:
 * когда UI вызывает API, в логах удобно иметь один id, по которому можно собрать всю цепочку событий
 * (ошибки, тайминги, связанные запросы).
 *
 * <p>Как работает:
 * - берём {@code X-Request-Id} из входящего запроса (если он есть);
 * - иначе генерируем UUID;
 * - кладём в MDC (ключ {@code requestId}) и добавляем в ответ как {@code X-Request-Id}.
 */
@Component
public class RequestIdFilter extends OncePerRequestFilter {

    private static final String HDR = "X-Request-Id";
    private static final String MDC_KEY = "requestId";

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String incoming = request.getHeader(HDR);
        String rid = (incoming == null || incoming.isBlank()) ? UUID.randomUUID().toString() : incoming.trim();
        MDC.put(MDC_KEY, rid);
        response.setHeader(HDR, rid);
        try {
            filterChain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_KEY);
        }
    }
}

