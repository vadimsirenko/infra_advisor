package com.infraadvisor.service.prometheus;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Разбор ответа Prometheus API v1 (query / query_range) по блоку {@code response_parse} из шаблона метрики.
 */
@Component
public class PrometheusResponseParser {

    private final ObjectMapper objectMapper = new ObjectMapper();

    public record TsValue(Instant ts, double value) {}

    public List<TsValue> parse(String responseBody, JsonNode responseParse) throws Exception {
        JsonNode root = objectMapper.readTree(responseBody);
        if (!"success".equalsIgnoreCase(root.path("status").asText())) {
            throw new IllegalArgumentException(
                    "Prometheus status не success: " + root.path("status").asText());
        }
        JsonNode dataType = root.path("data").path("resultType");
        String resultKind =
                responseParse != null && responseParse.has("result_kind")
                        ? responseParse.get("result_kind").asText("matrix").trim().toLowerCase()
                        : dataType.isMissingNode() || dataType.isNull()
                                ? "matrix"
                                : dataType.asText("matrix").trim().toLowerCase();

        JsonNode seriesArr = root.path("data").path("result");
        if (!seriesArr.isArray()) {
            return List.of();
        }

        JsonNode seriesCfg = responseParse == null ? null : responseParse.path("series");
        String mode =
                seriesCfg != null && seriesCfg.has("mode")
                        ? seriesCfg.get("mode").asText("label_match").trim().toLowerCase()
                        : "label_match";
        JsonNode labelMatch =
                seriesCfg != null && seriesCfg.has("label_match")
                        ? seriesCfg.get("label_match")
                        : null;

        String reduce =
                responseParse != null && responseParse.has("per_timestamp_reduce")
                        ? responseParse.get("per_timestamp_reduce").asText("max").trim().toLowerCase()
                        : "max";

        List<TsValue> rawPoints = new ArrayList<>();
        for (JsonNode item : seriesArr) {
            if (!item.isObject()) {
                continue;
            }
            JsonNode metric = item.path("metric");
            if (!metricLabelsMatch(metric, labelMatch, mode)) {
                continue;
            }
            if ("vector".equals(resultKind) || "scalar".equals(resultKind)) {
                JsonNode val = item.path("value");
                if (val.isArray() && val.size() >= 2) {
                    addPoint(rawPoints, val.get(0).asText(), val.get(1).asText());
                }
            } else {
                JsonNode values = item.path("values");
                if (values.isArray()) {
                    for (JsonNode pair : values) {
                        if (pair.isArray() && pair.size() >= 2) {
                            addPoint(rawPoints, pair.get(0).asText(), pair.get(1).asText());
                        }
                    }
                } else if (item.has("value")) {
                    JsonNode val = item.get("value");
                    if (val.isArray() && val.size() >= 2) {
                        addPoint(rawPoints, val.get(0).asText(), val.get(1).asText());
                    }
                }
            }
        }

        return reduceByTimestamp(rawPoints, reduce);
    }

    private static boolean metricLabelsMatch(JsonNode metric, JsonNode labelMatch, String mode) {
        if (!"label_match".equals(mode) || labelMatch == null || !labelMatch.isObject() || labelMatch.isEmpty()) {
            return true;
        }
        Iterator<Map.Entry<String, JsonNode>> it = labelMatch.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            String want = e.getValue().asText("");
            String got = metric.path(e.getKey()).asText("");
            if (isInstanceLikeLabel(e.getKey())) {
                want = stripPortIfAny(want);
                got = stripPortIfAny(got);
            }
            if (!want.equals(got)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isInstanceLikeLabel(String key) {
        if (key == null) return false;
        String k = key.trim().toLowerCase();
        return "instance".equals(k) || k.endsWith("_instance") || k.endsWith("instance");
    }

    /**
     * Prometheus often returns instance as "host:port".
     * For VM mapping we allow matching by hostname without port.
     */
    private static String stripPortIfAny(String s) {
        if (s == null) return "";
        String v = s.trim();
        int idx = v.lastIndexOf(':');
        if (idx <= 0 || idx >= v.length() - 1) return v;
        String tail = v.substring(idx + 1);
        for (int i = 0; i < tail.length(); i++) {
            if (!Character.isDigit(tail.charAt(i))) {
                return v;
            }
        }
        return v.substring(0, idx);
    }

    private static void addPoint(List<TsValue> out, String tsStr, String valStr) {
        double v = parseSample(valStr);
        if (Double.isNaN(v)) {
            return;
        }
        long sec = (long) Double.parseDouble(tsStr);
        out.add(new TsValue(Instant.ofEpochSecond(sec), v));
    }

    private static double parseSample(String s) {
        if (s == null || s.isBlank()) {
            return Double.NaN;
        }
        if ("NaN".equalsIgnoreCase(s) || "+Inf".equalsIgnoreCase(s) || "-Inf".equalsIgnoreCase(s)) {
            return Double.NaN;
        }
        try {
            return Double.parseDouble(s);
        } catch (NumberFormatException ex) {
            return Double.NaN;
        }
    }

    private static List<TsValue> reduceByTimestamp(List<TsValue> raw, String reduce) {
        Map<Instant, List<Double>> byTs = new HashMap<>();
        for (TsValue p : raw) {
            byTs.computeIfAbsent(p.ts(), k -> new ArrayList<>()).add(p.value());
        }
        List<TsValue> out = new ArrayList<>();
        for (Map.Entry<Instant, List<Double>> e : byTs.entrySet()) {
            List<Double> xs = e.getValue();
            double agg =
                    switch (reduce) {
                        case "min" -> xs.stream().mapToDouble(Double::doubleValue).min().orElse(Double.NaN);
                        case "avg" -> xs.stream().mapToDouble(Double::doubleValue).average().orElse(Double.NaN);
                        case "last" -> xs.get(xs.size() - 1);
                        default -> xs.stream().mapToDouble(Double::doubleValue).max().orElse(Double.NaN);
                    };
            if (!Double.isNaN(agg)) {
                out.add(new TsValue(e.getKey(), agg));
            }
        }
        out.sort((a, b) -> a.ts().compareTo(b.ts()));
        return out;
    }
}
