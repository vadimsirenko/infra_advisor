package com.infraadvisor.service;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.infraadvisor.config.AppProperties;
import com.infraadvisor.dto.ApiDtos.CollectorProbeResponse;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * Реальный HTTP к поднятому WireMock вместо внешних Prometheus/Keycloak: проверяем пути, статусы и
 * заголовки так, как это делает {@link CollectorProbeService} (java.net.http), без Spring-контекста.
 */
class CollectorProbeServiceWireMockTest {

    @RegisterExtension
    static final WireMockExtension wm =
            WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    /** Неиспользуемый в сценарии URL — лишь бы не совпадал с WireMock и не ушёл случайный вызов. */
    private static final String UNUSED_URL = "http://127.0.0.1:59999";

    private static CollectorProbeService serviceFor(String promUrl, String keycloakUrl) {
        AppProperties p =
                new AppProperties(
                        promUrl,
                        keycloakUrl,
                        "it-realm",
                        "cid",
                        "user",
                        "secret",
                        "password",
                        null,
                        9100);
        return new CollectorProbeService(p, new ObjectMapper());
    }

    private static String wmBase(WireMockExtension w) {
        return w.getRuntimeInfo().getHttpBaseUrl();
    }

    @Test
    @DisplayName("Prometheus: GET /api/v1/query_range — 200 и тело как у настоящего API")
    void prometheusProbe_ok() throws Exception {
        wm.stubFor(
                get(urlPathEqualTo("/api/v1/query_range"))
                        .withQueryParam("query", equalTo("up"))
                        .willReturn(
                                aResponse()
                                        .withStatus(200)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"status\":\"success\",\"data\":{\"resultType\":\"matrix\",\"result\":[]}}")));

        CollectorProbeService svc = serviceFor(wmBase(wm), UNUSED_URL);
        String payload =
                "{\"query\":\"up\",\"start\":\"2026-04-01T00:00:00Z\",\"end\":\"2026-04-01T01:00:00Z\",\"step\":60}";
        CollectorProbeResponse r = svc.runProbe("prometheus", payload);
        assertThat(r.httpStatus()).isEqualTo(200);
        assertThat(r.error()).isNull();
        assertThat(r.body()).contains("success");
        assertThat(r.body()).contains("matrix");
    }

    @Test
    @DisplayName("Prometheus: апстрим отвечает 503 — статус и тело доходят до пробы")
    void prometheusProbe_upstreamError() throws Exception {
        wm.stubFor(
                get(urlPathEqualTo("/api/v1/query_range"))
                        .willReturn(aResponse().withStatus(503).withBody("no healthy upstream")));

        CollectorProbeService svc = serviceFor(wmBase(wm), UNUSED_URL);
        String payload =
                "{\"query\":\"x\",\"start\":\"2026-04-01T00:00:00Z\",\"end\":\"2026-04-01T01:00:00Z\",\"step\":60}";
        CollectorProbeResponse r = svc.runProbe("prometheus", payload);
        assertThat(r.httpStatus()).isEqualTo(503);
        assertThat(r.body()).contains("no healthy upstream");
    }

    @Test
    @DisplayName("Keycloak: POST token + GET Admin API с Authorization: Bearer (как в сервисе)")
    void keycloakProbe_ok() throws Exception {
        wm.stubFor(
                post(urlEqualTo("/auth/realms/it-realm/protocol/openid-connect/token"))
                        .withHeader("Content-Type", containing("application/x-www-form-urlencoded"))
                        .willReturn(
                                aResponse()
                                        .withStatus(200)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"access_token\":\"stub-token\",\"token_type\":\"Bearer\",\"expires_in\":300}")));

        wm.stubFor(
                get(urlEqualTo("/auth/admin/realms/demo/events"))
                        .withHeader("Authorization", equalTo("Bearer stub-token"))
                        .willReturn(
                                aResponse()
                                        .withStatus(200)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody("{\"events\":[]}")));

        CollectorProbeService svc = serviceFor(UNUSED_URL, wmBase(wm));
        CollectorProbeResponse r =
                svc.runProbe("keycloak", "{\"path\":\"/admin/realms/demo/events\"}");
        assertThat(r.httpStatus()).isEqualTo(200);
        assertThat(r.error()).isNull();
        assertThat(r.body()).contains("events");
    }

    @Test
    @DisplayName("Keycloak: 401 на token — в error сообщение про токен")
    void keycloakProbe_tokenRejected() throws Exception {
        wm.stubFor(
                post(urlEqualTo("/auth/realms/it-realm/protocol/openid-connect/token"))
                        .willReturn(
                                aResponse()
                                        .withStatus(401)
                                        .withBody("{\"error\":\"invalid_grant\"}")));

        CollectorProbeService svc = serviceFor(UNUSED_URL, wmBase(wm));
        CollectorProbeResponse r =
                svc.runProbe("keycloak", "{\"path\":\"/admin/realms/demo/events\"}");
        assertThat(r.error()).isNotBlank();
        assertThat(r.error()).contains("токен");
    }
}
