package com.infraadvisor.repository;

import com.infraadvisor.domain.CollectTarget;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CollectTargetRepository extends JpaRepository<CollectTarget, Integer> {

    Optional<CollectTarget> findByContainerIdAndInfraType(Integer containerId, String infraType);

    Optional<CollectTarget> findByContainerIdAndOkdIdAndInfraType(
            Integer containerId, Integer okdId, String infraType);

    Optional<CollectTarget> findByVirtualMachineIdAndInfraType(Integer virtualMachineId, String infraType);

    Optional<CollectTarget> findByOkdIdAndInfraType(Integer okdId, String infraType);
}
