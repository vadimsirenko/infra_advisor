package com.infraadvisor.service.prometheus;

import com.infraadvisor.config.AppProperties;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class PrometheusRangeQueryClient {

    private static final Logger log = LoggerFactory.getLogger(PrometheusRangeQueryClient.class);

    private static final Duration TIMEOUT = Duration.ofSeconds(60);
    private static final int MAX_ATTEMPTS = 4;

    private final AppProperties appProperties;
    private final HttpClient httpClient;

    public PrometheusRangeQueryClient(AppProperties appProperties) {
        this.appProperties = appProperties;
        this.httpClient =
                HttpClient.newBuilder().connectTimeout(TIMEOUT).followRedirects(HttpClient.Redirect.NORMAL).build();
    }

    /**
     * GET /api/v1/query_range — сырое тело ответа JSON.
     *
     * <p>Повторы с backoff при сетевых сбоях и при 429/5xx, чтобы деградация Prometheus не «роняла» пул БД
     * из-за лавины быстрых повторных вызовов сверху (см. бэклог P1.1).
     */
    public HttpResult queryRange(String query, long startEpochSec, long endEpochSec, int stepSec) throws Exception {
        String base = appProperties.promUrl().replaceAll("/+$", "");
        String url = base + "/api/v1/query_range";
        String qs =
                "query="
                        + URLEncoder.encode(query == null ? "" : query, StandardCharsets.UTF_8)
                        + "&start="
                        + startEpochSec
                        + "&end="
                        + endEpochSec
                        + "&step="
                        + Math.max(1, stepSec);
        URI uri = URI.create(url + "?" + qs);

        Exception last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                HttpRequest req =
                        HttpRequest.newBuilder(uri).timeout(TIMEOUT).GET().build();
                HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
                int code = resp.statusCode();
                if (shouldRetryHttp(code) && attempt < MAX_ATTEMPTS) {
                    log.warn(
                            "Prometheus query_range HTTP {} (попытка {}/{}), повтор через backoff",
                            code,
                            attempt,
                            MAX_ATTEMPTS);
                    sleepBackoff(attempt);
                    continue;
                }
                return new HttpResult(code, resp.body());
            } catch (IOException ex) {
                last = ex;
                if (attempt == MAX_ATTEMPTS) {
                    throw ex;
                }
                log.warn(
                        "Prometheus query_range сеть: {} (попытка {}/{}), повтор",
                        ex.toString(),
                        attempt,
                        MAX_ATTEMPTS);
                sleepBackoff(attempt);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw ex;
            }
        }
        if (last != null) {
            throw last;
        }
        throw new IllegalStateException("Prometheus query_range: исчерпаны попытки без результата");
    }

    private static boolean shouldRetryHttp(int code) {
        return code == 429 || code == 502 || code == 503 || code == 504;
    }

    /** Небольшой джиттер, чтобы несколько воркеров не били в Prometheus синхронно. */
    private static void sleepBackoff(int attempt) throws InterruptedException {
        long base = 150L * (1L << (attempt - 1));
        long jitter = ThreadLocalRandom.current().nextLong(0, 120);
        Thread.sleep(Math.min(5000, base + jitter));
    }

    public record HttpResult(int status, String body) {}
}
