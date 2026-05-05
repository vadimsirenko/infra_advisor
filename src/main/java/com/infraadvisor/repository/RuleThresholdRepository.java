package com.infraadvisor.repository;

import com.infraadvisor.domain.RuleThreshold;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface RuleThresholdRepository extends JpaRepository<RuleThreshold, String> {

    @Query(
            """
            SELECT t FROM RuleThreshold t
            ORDER BY t.code
            """)
    List<RuleThreshold> findAllOrdered();
}

