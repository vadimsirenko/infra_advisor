package com.infraadvisor.repository;

import com.infraadvisor.domain.ProductEnvMetricConfig;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProductEnvMetricConfigRepository extends JpaRepository<ProductEnvMetricConfig, Integer> {

    Optional<ProductEnvMetricConfig> findByProductEnvironmentIdAndMetricId(Integer pecId, Integer metricId);
}
