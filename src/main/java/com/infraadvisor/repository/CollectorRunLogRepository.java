package com.infraadvisor.repository;

import com.infraadvisor.domain.CollectorRunLog;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CollectorRunLogRepository extends JpaRepository<CollectorRunLog, Integer> {

    List<CollectorRunLog> findAllByOrderByStartedAtDesc(Pageable pageable);
}
