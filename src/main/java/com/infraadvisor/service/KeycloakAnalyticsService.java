package com.infraadvisor.service;

import com.infraadvisor.dto.ApiDtos.KeycloakPivotDayValue;
import com.infraadvisor.dto.ApiDtos.KeycloakPivotResponse;
import com.infraadvisor.dto.ApiDtos.KeycloakPivotRow;
import com.infraadvisor.dto.ApiDtos.KeycloakUsersSummaryResponse;
import com.infraadvisor.dto.ApiDtos.KeycloakUsersSummaryRow;
import java.sql.Array;
import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class KeycloakAnalyticsService {

    private static final Map<String, String> METRIC_CODE =
            Map.of("login", "KC_LOGIN", "logout", "KC_LOGOUT", "error", "KC_LOGIN_ERROR");

    private final JdbcTemplate jdbc;

    private record MetaKey(int productId, int environmentId, String url) {}

    /** Строка «продукт + среда + URL Keycloak» для сводной таблицы (без чисел по дням). */
    private record KcPivotMetaRow(int productId, int environmentId, String url, String productName, String envName) {}

    /** Агрегат активности по пользователю и дню (режим breakdown / фильтр user). */
    private record KcActivityBreakdownRow(
            int productId, int environmentId, String url, String login, LocalDate activityDay, int val) {}

    /** Агрегат активности по дню без разбивки по логинам. */
    private record KcActivityAggRow(int productId, int environmentId, String url, LocalDate activityDay, int val) {}

    private static String metricCode(String metric) {
        return METRIC_CODE.getOrDefault(metric, "KC_LOGIN");
    }

    /**
     * Ряд значений по осям дат в том же порядке, что и {@code dates} в ответе API (удобно для таблицы и графиков).
     */
    private static List<KeycloakPivotDayValue> pivotDaySeries(List<String> dates, Map<String, Integer> dayVals) {
        List<KeycloakPivotDayValue> out = new ArrayList<>(dates.size());
        for (String d : dates) {
            out.add(new KeycloakPivotDayValue(d, dayVals.getOrDefault(d, 0)));
        }
        return out;
    }

    @Transactional(readOnly = true)
    public KeycloakPivotResponse getPivot(
            LocalDate fromDate,
            LocalDate toDate,
            String metric,
            String user,
            Integer envId,
            boolean breakdown) {
        String code = metricCode(metric);
        List<String> dates = new ArrayList<>();
        for (LocalDate d = fromDate; !d.isAfter(toDate); d = d.plusDays(1)) {
            dates.add(d.toString());
        }

        String envFilter = envId != null ? " AND am.environment_id = ? " : " ";
        String userFilter = user != null && !user.isBlank() ? " AND am.login = ? " : " ";

        List<Object> usersParams = new ArrayList<>();
        usersParams.add(Date.valueOf(fromDate));
        usersParams.add(Date.valueOf(toDate));
        usersParams.add(code);
        if (envId != null) {
            usersParams.add(envId);
        }
        List<String> allUsers =
                jdbc.query(
                        """
                        SELECT DISTINCT am.login
                        FROM app_metrics am
                        JOIN metric_catalog mc ON mc.id = am.metric_id
                        WHERE am.activity_date BETWEEN ? AND ?
                          AND mc.code = ?
                          AND am.login != ''
                        """
                                + envFilter
                                + """
                        ORDER BY am.login
                        """,
                        (rs, i) -> rs.getString(1),
                        usersParams.toArray());

        List<Object> metaParams = new ArrayList<>();
        metaParams.add(Date.valueOf(fromDate));
        metaParams.add(Date.valueOf(toDate));
        metaParams.add(code);
        if (envId != null) {
            metaParams.add(envId);
        }
        String metaSql =
                """
                SELECT DISTINCT am.product_id, am.environment_id, am.url,
                                p.name AS product_name, e.name AS env_name
                FROM app_metrics am
                JOIN metric_catalog mc ON mc.id  = am.metric_id
                JOIN product         p ON p.id   = am.product_id
                JOIN environment     e ON e.id   = am.environment_id
                WHERE am.activity_date BETWEEN ? AND ?
                  AND mc.code = ?
                """
                        + envFilter
                        + """
                ORDER BY p.name, e.name, am.url
                """;
        List<KcPivotMetaRow> rowsMeta =
                jdbc.query(
                        metaSql,
                        (rs, i) ->
                                new KcPivotMetaRow(
                                        rs.getInt("product_id"),
                                        rs.getInt("environment_id"),
                                        rs.getString("url"),
                                        rs.getString("product_name"),
                                        rs.getString("env_name")),
                        metaParams.toArray());

        Map<MetaKey, Map<String, Map<String, Integer>>> activityBd = new HashMap<>();
        Map<String, Map<String, Integer>> activity = new HashMap<>();

        if (breakdown || (user != null && !user.isBlank())) {
            List<Object> params = new ArrayList<>();
            params.add(Date.valueOf(fromDate));
            params.add(Date.valueOf(toDate));
            params.add(code);
            if (user != null && !user.isBlank()) {
                params.add(user);
            }
            if (envId != null) {
                params.add(envId);
            }
            String sql =
                    """
                    SELECT am.product_id, am.environment_id, am.url, am.login,
                           am.activity_date,
                           CASE WHEN SUM(am.value) > 0 THEN 1 ELSE 0 END AS val
                    FROM app_metrics am
                    JOIN metric_catalog mc ON mc.id = am.metric_id
                    WHERE am.activity_date BETWEEN ? AND ?
                      AND mc.code = ?
                      AND am.login != ''
                    """
                            + userFilter
                            + envFilter
                            + """
                    GROUP BY am.product_id, am.environment_id, am.url,
                             am.login, am.activity_date
                    """;
            for (KcActivityBreakdownRow r :
                    jdbc.query(
                            sql,
                            (rs, i) -> {
                                Date ad = rs.getDate("activity_date");
                                LocalDate day = ad == null ? null : ad.toLocalDate();
                                return new KcActivityBreakdownRow(
                                        rs.getInt("product_id"),
                                        rs.getInt("environment_id"),
                                        rs.getString("url"),
                                        rs.getString("login"),
                                        day,
                                        rs.getInt("val"));
                            },
                            params.toArray())) {
                int pid = r.productId();
                int eid = r.environmentId();
                String url = r.url();
                String login = r.login();
                if (r.activityDay() == null) {
                    continue;
                }
                String ad = r.activityDay().toString();
                int val = r.val();
                MetaKey key = new MetaKey(pid, eid, url);
                activityBd
                        .computeIfAbsent(key, k -> new HashMap<>())
                        .computeIfAbsent(login, k -> new HashMap<>())
                        .put(ad.substring(0, 10), val);
            }
        } else {
            List<Object> params2 = new ArrayList<>();
            params2.add(Date.valueOf(fromDate));
            params2.add(Date.valueOf(toDate));
            params2.add(code);
            if (envId != null) {
                params2.add(envId);
            }
            String sql2 =
                    """
                    SELECT am.product_id, am.environment_id, am.url,
                           am.activity_date, COUNT(DISTINCT am.login) AS val
                    FROM app_metrics am
                    JOIN metric_catalog mc ON mc.id = am.metric_id
                    WHERE am.activity_date BETWEEN ? AND ?
                      AND mc.code = ?
                      AND am.login != ''
                      AND am.value > 0
                    """
                            + envFilter
                            + """
                    GROUP BY am.product_id, am.environment_id, am.url, am.activity_date
                    """;
            for (KcActivityAggRow r :
                    jdbc.query(
                            sql2,
                            (rs, i) -> {
                                Date ad = rs.getDate("activity_date");
                                LocalDate day = ad == null ? null : ad.toLocalDate();
                                return new KcActivityAggRow(
                                        rs.getInt("product_id"),
                                        rs.getInt("environment_id"),
                                        rs.getString("url"),
                                        day,
                                        rs.getInt("val"));
                            },
                            params2.toArray())) {
                int pid = r.productId();
                int eid = r.environmentId();
                String url = r.url();
                if (r.activityDay() == null) {
                    continue;
                }
                String ad = r.activityDay().toString();
                int val = r.val();
                String key = pid + "|" + eid + "|" + url;
                activity.computeIfAbsent(key, k -> new HashMap<>()).put(ad.substring(0, 10), val);
            }
        }

        List<KeycloakPivotRow> rowsOut = new ArrayList<>();
        if (breakdown || (user != null && !user.isBlank())) {
            for (KcPivotMetaRow meta : rowsMeta) {
                int pid = meta.productId();
                int eid = meta.environmentId();
                String url = meta.url();
                String productName = meta.productName();
                String envName = meta.envName();
                MetaKey key = new MetaKey(pid, eid, url);
                Map<String, Map<String, Integer>> byLogin = activityBd.getOrDefault(key, Map.of());
                Set<String> logins = new TreeSet<>(byLogin.keySet());
                for (String login : logins) {
                    Map<String, Integer> dayVals = byLogin.getOrDefault(login, Map.of());
                    boolean any = false;
                    for (String d : dates) {
                        if (dayVals.getOrDefault(d, 0) != 0) {
                            any = true;
                            break;
                        }
                    }
                    if (!any) {
                        continue;
                    }
                    rowsOut.add(
                            new KeycloakPivotRow(
                                    pid,
                                    productName,
                                    envName,
                                    url == null || url.isBlank() ? "—" : url,
                                    login,
                                    pivotDaySeries(dates, dayVals)));
                }
            }
        } else {
            for (KcPivotMetaRow meta : rowsMeta) {
                int pid = meta.productId();
                int eid = meta.environmentId();
                String url = meta.url();
                String productName = meta.productName();
                String envName = meta.envName();
                String key = pid + "|" + eid + "|" + url;
                Map<String, Integer> dayVals = activity.getOrDefault(key, Map.of());
                rowsOut.add(
                        new KeycloakPivotRow(
                                pid,
                                productName,
                                envName,
                                url == null || url.isBlank() ? "—" : url,
                                null,
                                pivotDaySeries(dates, dayVals)));
            }
        }

        return new KeycloakPivotResponse(dates, rowsOut, allUsers);
    }

    @Transactional(readOnly = true)
    public KeycloakUsersSummaryResponse usersSummary(LocalDate fromDate, LocalDate toDate, String metric, Integer envId) {
        String code = metricCode(metric);
        String envFilter = envId != null ? " AND am.environment_id = ? " : " ";
        List<Object> params = new ArrayList<>();
        params.add(Date.valueOf(fromDate));
        params.add(Date.valueOf(toDate));
        params.add(code);
        if (envId != null) {
            params.add(envId);
        }
        String sql =
                """
                SELECT
                    am.product_id,
                    p.name                                          AS product_name,
                    e.name                                          AS env_name,
                    am.url,
                    array_agg(DISTINCT am.login ORDER BY am.login)  AS users
                FROM app_metrics am
                JOIN metric_catalog mc ON mc.id = am.metric_id
                JOIN product         p ON p.id  = am.product_id
                JOIN environment     e ON e.id  = am.environment_id
                WHERE am.activity_date BETWEEN ? AND ?
                  AND mc.code = ?
                  AND am.login != ''
                  AND am.value > 0
                """
                        + envFilter
                        + """
                GROUP BY am.product_id, am.environment_id, am.url, p.name, e.name
                ORDER BY p.name, e.name
                """;
        List<KeycloakUsersSummaryRow> rows =
                jdbc.query(
                        sql,
                        (rs, rowNum) -> {
                            int productId = rs.getInt("product_id");
                            String productName = rs.getString("product_name");
                            String envName = rs.getString("env_name");
                            String url = rs.getString("url");
                            Array arr = rs.getArray("users");
                            List<String> users = new ArrayList<>();
                            if (arr != null) {
                                Object[] oo = (Object[]) arr.getArray();
                                for (Object o : oo) {
                                    if (o != null) {
                                        users.add(String.valueOf(o));
                                    }
                                }
                            }
                            return new KeycloakUsersSummaryRow(
                                    productId,
                                    productName,
                                    envName,
                                    url == null || url.isBlank() ? "—" : url,
                                    users);
                        },
                        params.toArray());
        return new KeycloakUsersSummaryResponse(rows);
    }
}
