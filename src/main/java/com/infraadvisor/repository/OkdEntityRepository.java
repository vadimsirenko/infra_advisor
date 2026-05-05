package com.infraadvisor.repository;

import com.infraadvisor.domain.OkdEntity;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OkdEntityRepository extends JpaRepository<OkdEntity, Integer> {

    Optional<OkdEntity> findByProductEnvironment_Id(Integer productEnvironmentId);

    /** Поля для UI / API (snake_case в JSON собирается в контроллере). */
    interface OkdListRow {
        Integer getId();

        String getNamespace();

        Integer getProductEnvironmentId();

        Integer getProductId();

        Integer getEnvironmentId();
    }

    @Query(
            """
            SELECT o.id AS id,
                   o.namespace AS namespace,
                   a.id AS productEnvironmentId,
                   a.applicationId AS productId,
                   a.contourTypeId AS environmentId
            FROM OkdEntity o
            JOIN o.productEnvironment a
            WHERE (:pid IS NULL OR a.applicationId = :pid)
              AND (:eid IS NULL OR a.contourTypeId = :eid)
            ORDER BY a.applicationId, a.contourTypeId, o.namespace
            """)
    List<OkdListRow> listForFilters(@Param("pid") Integer pid, @Param("eid") Integer eid);
}
