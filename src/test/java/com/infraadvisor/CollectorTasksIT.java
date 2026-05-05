package com.infraadvisor;

import static org.assertj.core.api.Assertions.assertThat;

import com.infraadvisor.testsupport.PostgresIntegrationTestBase;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.ResponseEntity;

public class CollectorTasksIT extends PostgresIntegrationTestBase {

    @Autowired private TestRestTemplate rest;

    @Test
    @DisplayName("GET /collector/tasks: отдаёт список задач для CronJob")
    void collectorTasksReturnsList() {
        ResponseEntity<Map> resp = rest.getForEntity("/collector/tasks", Map.class);
        assertThat(resp.getStatusCode().is2xxSuccessful()).isTrue();

        Map<?, ?> body = resp.getBody();
        assertThat(body).isNotNull();
        Object tasksObj = body.get("tasks");
        assertThat(tasksObj).as("tasks должен быть массивом").isInstanceOf(List.class);

        List<?> tasks = (List<?>) tasksObj;
        assertThat(tasks).as("на test seed должны быть задачи").isNotEmpty();

        Object first = tasks.get(0);
        assertThat(first).isInstanceOf(Map.class);
        Map<?, ?> t = (Map<?, ?>) first;

        assertThat(Integer.parseInt(String.valueOf(t.get("collect_target_id")))).isGreaterThan(0);
        assertThat(Integer.parseInt(String.valueOf(t.get("metric_id")))).isGreaterThan(0);
        assertThat(Integer.parseInt(String.valueOf(t.get("step_sec")))).isGreaterThan(0);
    }

    @Test
    @DisplayName("POST /collector/run-scheduled (dry_run): только подсчёт групп, без run_id")
    void scheduledDryRunWorks() {
        ResponseEntity<Map> resp = rest.postForEntity("/collector/run-scheduled", Map.of("days", 3, "dry_run", true), Map.class);
        assertThat(resp.getStatusCode().is2xxSuccessful()).isTrue();

        Map<?, ?> body = resp.getBody();
        assertThat(body).isNotNull();
        assertThat(body.get("run_id")).isNull();
        int rq = Integer.parseInt(String.valueOf(body.get("runs_queued")));
        assertThat(rq).isGreaterThan(0);
        assertThat(String.valueOf(body.get("status"))).isEqualTo("dry_run");
    }

    @Test
    @DisplayName("POST /collector/run-scheduled: две даты (dry_run)")
    void scheduledDryRunWithDateRange() {
        ResponseEntity<Map> resp =
                rest.postForEntity(
                        "/collector/run-scheduled",
                        Map.of("from_date", "2026-04-01", "to_date", "2026-04-03", "dry_run", true),
                        Map.class);
        assertThat(resp.getStatusCode().is2xxSuccessful()).isTrue();

        Map<?, ?> body = resp.getBody();
        assertThat(body).isNotNull();
        assertThat(body.get("run_id")).isNull();
        assertThat(Integer.parseInt(String.valueOf(body.get("runs_queued")))).isGreaterThan(0);
        assertThat(String.valueOf(body.get("status"))).isEqualTo("dry_run");
    }

    @Test
    @DisplayName("POST /collector/run-scheduled: ставит в очередь по одной записи на группу")
    void scheduledQueuesOneRowPerGroup() {
        ResponseEntity<Map> resp =
                rest.postForEntity("/collector/run-scheduled", Map.of("days", 2, "dry_run", false), Map.class);
        assertThat(resp.getStatusCode().is2xxSuccessful()).isTrue();
        Map<?, ?> body = resp.getBody();
        assertThat(body).isNotNull();
        assertThat(String.valueOf(body.get("status"))).isEqualTo("queued");
        int rq = Integer.parseInt(String.valueOf(body.get("runs_queued")));
        assertThat(rq).isGreaterThan(0);
        assertThat(body.get("run_id")).isNotNull();
        Object idsObj = body.get("run_ids");
        assertThat(idsObj).isInstanceOf(List.class);
        assertThat(((List<?>) idsObj)).hasSize(rq);
    }

    @Test
    @DisplayName("GET /collector/groups: отдаёт группы (metric_id + scope)")
    void collectorGroupsReturnsList() {
        ResponseEntity<Map> resp = rest.getForEntity("/collector/groups", Map.class);
        assertThat(resp.getStatusCode().is2xxSuccessful()).isTrue();

        Map<?, ?> body = resp.getBody();
        assertThat(body).isNotNull();
        Object groupsObj = body.get("groups");
        assertThat(groupsObj).isInstanceOf(List.class);
        List<?> groups = (List<?>) groupsObj;
        assertThat(groups).isNotEmpty();

        Map<?, ?> g = (Map<?, ?>) groups.get(0);
        assertThat(String.valueOf(g.get("infra_type"))).isNotBlank();
        assertThat(Integer.parseInt(String.valueOf(g.get("metric_id")))).isGreaterThan(0);
        assertThat(String.valueOf(g.get("scope_type"))).isNotBlank();
        assertThat(Integer.parseInt(String.valueOf(g.get("scope_id")))).isGreaterThan(0);
        assertThat(Integer.parseInt(String.valueOf(g.get("step_sec")))).isGreaterThan(0);
        assertThat(Integer.parseInt(String.valueOf(g.get("members_count")))).isGreaterThan(0);
    }
}

