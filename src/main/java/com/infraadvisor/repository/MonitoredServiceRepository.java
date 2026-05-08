package com.infraadvisor.repository;

import com.infraadvisor.domain.MonitoredService;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MonitoredServiceRepository extends JpaRepository<MonitoredService, Integer> {

    interface ServiceViewRow {
        Integer getId();

        String getCode();

        String getName();

        Integer getProductId();

        Integer getEnvironmentId();

        String getInfraType();

        Integer getOkdPodId();

        Integer getReplicCount();

        Integer getOkdId();

        String getNamespace();
    }

    /**
     * Сервисы, достижимые по цепочке {@code okd_pod} → PEC. Фильтр по {@code product_id}/{@code
     * environment_id} — из PEC; при {@code catalogInfraType} требуется, чтобы у сервиса был
     * collect-конфиг с метрикой с этим {@code metric_catalog.infra_type}.
     */
    @Query(
            value =
                    """
                    SELECT DISTINCT s.*
                    FROM container s
                    JOIN okd_pod p ON p.container_id = s.id
                    JOIN okd o ON o.id = p.okd_id
                    JOIN product_environment pec ON pec.id = o.product_environment_id
                    WHERE COALESCE(:productId, pec.product_id) = pec.product_id
                      AND COALESCE(:environmentId, pec.environment_id) = pec.environment_id
                      AND (:catalogInfraType IS NULL OR EXISTS (
                        SELECT 1
                        FROM container_collect_config mcc
                        JOIN metric_catalog mc ON mc.id = mcc.metric_id
                        WHERE mcc.container_id = s.id AND mc.infra_type = :catalogInfraType
                      ))
                    ORDER BY s.code
                    """,
            nativeQuery = true)
    List<MonitoredService> findLinkedViaOkdPec(
            @Param("productId") Integer productId,
            @Param("environmentId") Integer environmentId,
            @Param("catalogInfraType") String catalogInfraType);

    @Query(
            value =
                    """
                    SELECT DISTINCT
                        s.id   AS id,
                        s.code AS code,
                        s.name AS name,
                        pec.product_id     AS productId,
                        pec.environment_id AS environmentId,
                        'okd_container' AS infraType,
                        p.id               AS okdPodId,
                        p.replic_count     AS replicCount,
                        o.id               AS okdId,
                        o.namespace        AS namespace
                    FROM container s
                    JOIN okd_pod p ON p.container_id = s.id
                    JOIN okd o ON o.id = p.okd_id
                    JOIN product_environment pec ON pec.id = o.product_environment_id
                    WHERE COALESCE(:productId, pec.product_id) = pec.product_id
                      AND COALESCE(:environmentId, pec.environment_id) = pec.environment_id
                    ORDER BY s.code, pec.product_id, pec.environment_id
                    """,
            nativeQuery = true)
    List<ServiceViewRow> findServiceViewsViaOkdPec(
            @Param("productId") Integer productId, @Param("environmentId") Integer environmentId);

    @Query(
            value =
                    """
                    SELECT DISTINCT s.*
                    FROM container s
                    WHERE EXISTS (
                        SELECT 1
                        FROM container_collect_config mcc
                        JOIN metric_catalog mc ON mc.id = mcc.metric_id
                        WHERE mcc.container_id = s.id AND mc.infra_type = 'keycloak'
                    )
                    ORDER BY s.code
                    """,
            nativeQuery = true)
    List<MonitoredService> findWithKeycloakCollectConfig();

    @Query(
            value =
                    """
                    SELECT DISTINCT
                        s.id   AS id,
                        s.code AS code,
                        s.name AS name,
                        NULL::int AS productId,
                        NULL::int AS environmentId,
                        'keycloak' AS infraType,
                        NULL::int AS okdPodId,
                        NULL::int AS replicCount,
                        NULL::int AS okdId,
                        NULL::varchar AS namespace
                    FROM container s
                    WHERE EXISTS (
                        SELECT 1
                        FROM container_collect_config mcc
                        JOIN metric_catalog mc ON mc.id = mcc.metric_id
                        WHERE mcc.container_id = s.id AND mc.infra_type = 'keycloak'
                    )
                    ORDER BY s.code
                    """,
            nativeQuery = true)
    List<ServiceViewRow> findServiceViewsKeycloak();

    @Query(
            value =
                    """
                    SELECT
                        s.id   AS id,
                        s.code AS code,
                        s.name AS name,
                        pec.product_id     AS productId,
                        pec.environment_id AS environmentId,
                        COALESCE(
                          (
                            SELECT mc.infra_type
                            FROM container_collect_config mcc
                            JOIN metric_catalog mc ON mc.id = mcc.metric_id
                            WHERE mcc.container_id = s.id
                            ORDER BY
                              CASE COALESCE(mc.infra_type, '')
                                WHEN 'okd_container' THEN 0
                                WHEN 'okd'         THEN 1
                                WHEN 'vm'          THEN 2
                                WHEN 'keycloak'    THEN 3
                                ELSE 4
                              END,
                              mc.id
                            LIMIT 1
                          ),
                          'okd_container'
                        ) AS infraType,
                        p.id        AS okdPodId,
                        p.replic_count AS replicCount,
                        o.id        AS okdId,
                        o.namespace AS namespace
                    FROM container s
                    LEFT JOIN okd_pod p ON p.container_id = s.id
                    LEFT JOIN okd o ON o.id = p.okd_id
                    LEFT JOIN product_environment pec ON pec.id = o.product_environment_id
                    WHERE s.id = :id
                    ORDER BY p.id NULLS LAST
                    LIMIT 1
                    """,
            nativeQuery = true)
    ServiceViewRow findServiceViewById(@Param("id") int id);

    @Query(
            value =
                    """
                    SELECT
                        s.id   AS id,
                        s.code AS code,
                        s.name AS name,
                        pec.product_id     AS productId,
                        pec.environment_id AS environmentId,
                        'okd_container' AS infraType,
                        p.id        AS okdPodId,
                        p.replic_count AS replicCount,
                        o.id        AS okdId,
                        o.namespace AS namespace
                    FROM container s
                    JOIN okd_pod p ON p.container_id = s.id
                    JOIN okd o ON o.id = p.okd_id
                    JOIN product_environment pec ON pec.id = o.product_environment_id
                    WHERE s.id = :id
                      AND pec.environment_id = :environmentId
                    ORDER BY p.id
                    LIMIT 1
                    """,
            nativeQuery = true)
    ServiceViewRow findServiceViewByIdAndEnvironmentId(
            @Param("id") int id, @Param("environmentId") int environmentId);
}
