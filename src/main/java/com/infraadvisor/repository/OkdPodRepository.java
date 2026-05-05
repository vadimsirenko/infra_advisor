package com.infraadvisor.repository;

import com.infraadvisor.domain.OkdPodEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OkdPodRepository extends JpaRepository<OkdPodEntity, Integer> {

    boolean existsByOkd_IdAndService_Id(Integer okdId, Integer containerId);

    boolean existsByOkd_IdAndService_IdAndIdNot(Integer okdId, Integer containerId, Integer id);
}
