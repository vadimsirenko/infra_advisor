package com.infraadvisor.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infraadvisor.config.AppProperties;
import com.infraadvisor.dto.ApiDtos.CollectorProbeResponse;
import com.infraadvisor.dto.ApiDtos.CollectorUiEntry;
import com.infraadvisor.dto.ApiDtos.CollectorUiItem;
import com.infraadvisor.dto.ApiDtos.CollectorUiResponse;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class CollectorProbeService {

    /** Подсказки и примеры полезной нагрузки — порядок совпадает с выпадающим списком в UI. */
    private static final List<CollectorUiEntry> PROBE_UI_ENTRIES =
            List.of(
                    new CollectorUiEntry(
                            "prometheus",
                            new CollectorUiItem(
                                    "Пример (по методологии) — CPU usage контейнера в OKD в ядрах: "
                                            + "sum by (namespace,pod,container) (rate(container_cpu_usage_seconds_total{namespace=\"ksdp-test\",container!=\"\",container=\"restrictions\"}[5m]))",
                                    "sum by (namespace,pod,container) (rate(container_cpu_usage_seconds_total{namespace=\"ksdp-test\",container!=\"\",container=\"restrictions\"}[5m]))")),
                    new CollectorUiEntry(
                            "keycloak",
                            new CollectorUiItem(
                                    "Пример ниже — путь Admin API с query (префикс {KEYCLOAK_URL}/auth подставит бэкенд).\n"
                                            + "Допустимы однострочный JSON с «path»/«params» или полный https:// URL.",
                                    "/admin/realms/inplan-test/events?max=5")),
                    new CollectorUiEntry(
                            "docker",
                            new CollectorUiItem(
                                    "Не поддерживается: API вернёт ошибку в поле error (без HTTP к Docker).\n"
                                            + "Для реальной проверки сети используйте «prometheus» или «keycloak».",
                                    "-")));

    private final AppProperties appProperties;
    private final ObjectMapper objectMapper;

    private static final Duration PROBE_TIMEOUT = Duration.ofSeconds(10);

    public CollectorUiResponse testUi() {
        return new CollectorUiResponse(PROBE_UI_ENTRIES);
    }

    public CollectorProbeResponse runProbe(String collector, String payload) throws Exception {
        String key = collector == null ? "" : collector.trim().toLowerCase();
        return switch (key) {
            case "prometheus" -> probePrometheus(payload);
            case "keycloak" -> probeKeycloak(payload);
            case "docker" ->
                    res(
                            collector,
                            null,
                            "",
                            "Сборщик Docker не поддерживается: внешний запрос не выполняется. "
                                    + "Используйте тип «prometheus» или «keycloak».");
            default -> res(collector, null, "", "Неизвестный сборщик: " + collector);
        };
    }

    private static CollectorProbeResponse res(String collector, Integer status, String body, String error) {
        return new CollectorProbeResponse(collector, status, body, error);
    }

    private CollectorProbeResponse probePrometheus(String payload) throws Exception {
        PromCtx ctx = parsePrometheusPayload(payload);
        String base = appProperties.promUrl().replaceAll("/+$", "");
        String url = base + "/api/v1/query_range";
        String qs =
                "query="
                        + URLEncoder.encode(ctx.query(), StandardCharsets.UTF_8)
                        + "&start="
                        + ctx.startEpoch()
                        + "&end="
                        + ctx.endEpoch()
                        + "&step="
                        + ctx.step();
        HttpClient client = HttpClient.newHttpClient();
        HttpRequest req =
                HttpRequest.newBuilder(URI.create(url + "?" + qs))
                        .timeout(PROBE_TIMEOUT)
                        .GET()
                        .build();
        try {
            HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString());
            String body = prettyJson(resp.body());
            return res("prometheus", resp.statusCode(), body, null);
        } catch (IOException e) {
            return res(
                    "prometheus",
                    null,
                    "",
                    "Не удалось подключиться к Prometheus по адресу: "
                            + base
                            + "\n"
                            + "Проверьте переменную окружения PROM_URL (в docker обычно нужен host.docker.internal).");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return res("prometheus", null, "", "Запрос к Prometheus был прерван (Interrupted).");
        }
    }

    private CollectorProbeResponse probeKeycloak(String payload) throws Exception {
        KcUrl kc = parseKeycloakPayload(payload);
        String token = fetchKeycloakToken();
        if (token == null) {
            return res("keycloak", null, "", "Не удалось получить токен Keycloak (проверьте KEYCLOAK_* в окружении)");
        }
        String q =
                kc.params().isEmpty()
                        ? ""
                        : kc.params().entrySet().stream()
                                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8)
                                        + "="
                                        + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                                .collect(Collectors.joining("&"));
        String full = kc.url() + (q.isEmpty() ? "" : "?" + q);
        HttpClient client = HttpClient.newHttpClient();
        HttpRequest req =
                HttpRequest.newBuilder(URI.create(full))
                        .header("Authorization", "Bearer " + token)
                        .timeout(PROBE_TIMEOUT)
                        .GET()
                        .build();
        try {
            HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString());
            return res("keycloak", resp.statusCode(), prettyJson(resp.body()), null);
        } catch (IOException e) {
            return res(
                    "keycloak",
                    null,
                    "",
                    "Не удалось подключиться к Keycloak по адресу: "
                            + appProperties.keycloakUrl()
                            + "\n"
                            + "Проверьте переменную окружения KEYCLOAK_URL (в docker обычно нужен host.docker.internal).");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return res("keycloak", null, "", "Запрос к Keycloak был прерван (Interrupted).");
        }
    }

    private String fetchKeycloakToken() throws Exception {
        String url =
                appProperties.keycloakUrl().replaceAll("/+$", "")
                        + "/auth/realms/"
                        + appProperties.keycloakAuthRealm()
                        + "/protocol/openid-connect/token";
        String body =
                "username="
                        + urlEnc(appProperties.keycloakUsername())
                        + "&password="
                        + urlEnc(appProperties.keycloakPassword())
                        + "&grant_type="
                        + urlEnc(appProperties.keycloakGrantType())
                        + "&client_id="
                        + urlEnc(appProperties.keycloakClientId());
        String withSecret = body;
        if (appProperties.keycloakClientSecret() != null && !appProperties.keycloakClientSecret().isBlank()) {
            withSecret += "&client_secret=" + urlEnc(appProperties.keycloakClientSecret());
        }
        HttpClient client = HttpClient.newHttpClient();
        HttpRequest req =
                HttpRequest.newBuilder(URI.create(url))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString(withSecret))
                        .build();
        try {
            HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200) {
                return null;
            }
            JsonNode n = objectMapper.readTree(resp.body());
            JsonNode t = n.get("access_token");
            return t != null && t.isTextual() ? t.asText() : null;
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    private static String urlEnc(String s) {
        return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8);
    }

    private record PromCtx(String query, ZonedDateTime start, ZonedDateTime end, int step) {
        long startEpoch() {
            return start.toEpochSecond();
        }

        long endEpoch() {
            return end.toEpochSecond();
        }
    }

    private PromCtx parsePrometheusPayload(String payload) throws Exception {
        String text = payload == null ? "" : payload.trim();
        if (text.isEmpty()) {
            throw new IllegalArgumentException("Введите PromQL-запрос или JSON с полем «query»");
        }
        ZoneId z = ZoneId.systemDefault();
        LocalDate y = LocalDate.now(z).minusDays(1);
        ZonedDateTime start = y.atStartOfDay(z);
        ZonedDateTime end = y.plusDays(1).atStartOfDay(z).minusNanos(1);
        int step = 60;
        if (text.startsWith("{")) {
            JsonNode o = objectMapper.readTree(text);
            if (o.isObject() && o.has("query")) {
                String q = o.get("query").asText("").trim();
                if (q.isEmpty()) {
                    throw new IllegalArgumentException("В JSON поле «query» не может быть пустым");
                }
                if (o.has("start")) {
                    start = ZonedDateTime.parse(o.get("start").asText());
                }
                if (o.has("end")) {
                    end = ZonedDateTime.parse(o.get("end").asText());
                }
                if (o.has("step")) {
                    step = Math.max(1, o.get("step").asInt(60));
                }
                return new PromCtx(q, start, end, step);
            }
        }
        return new PromCtx(text, start, end, step);
    }

    private record KcUrl(String url, Map<String, String> params) {}

    private KcUrl parseKeycloakPayload(String payload) throws Exception {
        String text = payload == null ? "" : payload.trim();
        if (text.isEmpty()) {
            throw new IllegalArgumentException("Введите путь Admin API, URL или JSON с полем «path»");
        }
        if (text.startsWith("{")) {
            JsonNode o = objectMapper.readTree(text);
            if (o.isObject()) {
                String path = "";
                if (o.has("path")) {
                    path = o.get("path").asText("").trim();
                }
                if (path.isEmpty() && o.has("url")) {
                    path = o.get("url").asText("").trim();
                }
                if (path.isEmpty()) {
                    throw new IllegalArgumentException("В JSON нужны «path» или «url»");
                }
                Map<String, String> pm = new LinkedHashMap<>();
                if (o.has("params") && o.get("params").isObject()) {
                    o.get("params")
                            .fields()
                            .forEachRemaining(e -> pm.put(e.getKey(), e.getValue().asText()));
                }
                return new KcUrl(keycloakAdminUrl(path), pm);
            }
        }
        if (text.startsWith("http://") || text.startsWith("https://")) {
            URI u = URI.create(text);
            String base = u.getScheme() + "://" + u.getHost() + u.getPath();
            Map<String, String> pm = new LinkedHashMap<>();
            if (u.getQuery() != null) {
                for (String p : u.getQuery().split("&")) {
                    int i = p.indexOf('=');
                    if (i > 0) {
                        pm.put(
                                java.net.URLDecoder.decode(p.substring(0, i), StandardCharsets.UTF_8),
                                java.net.URLDecoder.decode(p.substring(i + 1), StandardCharsets.UTF_8));
                    }
                }
            }
            return new KcUrl(base, pm);
        }
        return new KcUrl(keycloakAdminUrl(text), Map.of());
    }

    private String keycloakAdminUrl(String path) {
        String p = path == null ? "" : path.trim();
        String base = appProperties.keycloakUrl().replaceAll("/+$", "");
        if (p.startsWith("http://") || p.startsWith("https://")) {
            return p;
        }
        if (!p.startsWith("/")) {
            p = "/" + p;
        }
        return base + "/auth" + p;
    }

    private static String prettyJson(String text) {
        String t = text == null ? "" : text.strip();
        if (t.isEmpty()) {
            return text;
        }
        try {
            Object o = new ObjectMapper().readValue(t, Object.class);
            return new ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(o);
        } catch (Exception e) {
            return text;
        }
    }
}
