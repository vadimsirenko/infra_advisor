package com.infraadvisor.repository;

import com.infraadvisor.domain.VirtualMachineEntity;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface VirtualMachineEntityRepository extends JpaRepository<VirtualMachineEntity, Integer> {

    List<VirtualMachineEntity> findByProductEnvironment_IdOrderByIdAsc(Integer productEnvironmentId);

    Optional<VirtualMachineEntity> findFirstByProductEnvironment_IdAndHostNameIgnoreCase(
            Integer productEnvironmentId, String hostName);

    interface VmListRow {
        Integer getId();

        String getHostName();

        String getIp();

        Integer getProductEnvironmentId();

        Integer getProductId();

        Integer getEnvironmentId();
    }

    @Query(
            """
            SELECT v.id AS id,
                   v.hostName AS hostName,
                   v.ip AS ip,
                   a.id AS productEnvironmentId,
                   a.applicationId AS productId,
                   a.contourTypeId AS environmentId
            FROM VirtualMachineEntity v
            JOIN v.productEnvironment a
            WHERE (:pid IS NULL OR a.applicationId = :pid)
              AND (:eid IS NULL OR a.contourTypeId = :eid)
            ORDER BY a.applicationId, a.contourTypeId, v.hostName, v.ip
            """)
    List<VmListRow> listForFilters(@Param("pid") Integer pid, @Param("eid") Integer eid);
}
