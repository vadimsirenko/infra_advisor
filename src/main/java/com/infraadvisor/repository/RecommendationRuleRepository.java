package com.infraadvisor.repository;

import com.infraadvisor.domain.RecommendationRule;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface RecommendationRuleRepository extends JpaRepository<RecommendationRule, Integer> {

    @Query(
            """
            SELECT r FROM RecommendationRule r
            ORDER BY r.infraType, r.priority
            """)
    List<RecommendationRule> findAllOrdered();

    @Query(
            """
            SELECT r FROM RecommendationRule r
            WHERE r.enabled = true AND r.formula IS NOT NULL
            ORDER BY r.infraType, r.priority
            """)
    List<RecommendationRule> findEnabledWithFormula();
}
