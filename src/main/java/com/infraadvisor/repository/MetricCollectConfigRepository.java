package com.infraadvisor.repository;

import com.infraadvisor.domain.MetricCollectConfig;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MetricCollectConfigRepository extends JpaRepository<MetricCollectConfig, Integer> {

    List<MetricCollectConfig> findByContainerIdOrderByMetricId(Integer containerId);

    Optional<MetricCollectConfig> findByContainerIdAndMetricId(Integer containerId, Integer metricId);

    List<MetricCollectConfig> findByHandlerTypeAndMetricId(String handlerType, Integer metricId);
}
