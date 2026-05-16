package com.infraadvisor.testsupport;

import java.sql.Connection;
import java.nio.charset.Charset;
import javax.sql.DataSource;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            // Tests seed DB manually; background schedulers may hit non-existent tables and introduce flakiness.
            "collector.run-worker.enabled=false",
            // В тестах защита не нужна: иначе все TestRestTemplate вызовы придётся авторизовывать.
            "infra-advisor.security.basic.enabled=false",
            // Чистая БД перед каждым IT-классом (общий контейнер): clean + migrate в @BeforeAll.
            "spring.flyway.clean-disabled=false"
        })
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public abstract class PostgresIntegrationTestBase {

    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:15.7")
                    .withDatabaseName("infra_advisor")
                    .withUsername("metrics")
                    .withPassword("metrics");

    private static final Charset SQL_SCRIPT_CHARSET = Charset.forName("UTF-8");

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        boolean dockerOk;
        try {
            dockerOk = DockerClientFactory.instance().isDockerAvailable();
        } catch (Throwable t) {
            dockerOk = false;
        }
        Assumptions.assumeTrue(dockerOk, "Docker is not available for Testcontainers");

        ensureStarted();

        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
    }

    private static final Object START_LOCK = new Object();

    private static void ensureStarted() {
        if (POSTGRES.isRunning()) return;
        synchronized (START_LOCK) {
            if (POSTGRES.isRunning()) return;
            POSTGRES.start();
        }
    }

    @Autowired private DataSource dataSource;
    @Autowired private Flyway flyway;

    @BeforeAll
    void initDb() throws Exception {
        // Один контейнер Postgres на все IT: как раньше с DROP в init.sql, перед классом — чистая схема + Flyway + тестовый сид.
        flyway.clean();
        flyway.migrate();
        try (Connection c = dataSource.getConnection()) {
            execSql(c, new ClassPathResource("fill_data_tests.sql"));
        }
    }

    private static void execSql(Connection c, Resource r) {
        ScriptUtils.executeSqlScript(c, new EncodedResource(r, SQL_SCRIPT_CHARSET));
    }

    /** Привязать тэг к правилу (нужно для {@code AnalysisService} — пересечение тэгов правила и ресурса). */
    protected void linkRuleTag(org.springframework.jdbc.core.JdbcTemplate jdbc, int ruleId, String tagCode) {
        jdbc.update(
                """
                INSERT INTO recommendation_rule_tag (rule_id, tag_id)
                SELECT ?, t.id FROM tag t WHERE t.code = ?
                ON CONFLICT DO NOTHING
                """,
                ruleId,
                tagCode);
    }
}

