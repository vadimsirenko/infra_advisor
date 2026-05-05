package com.infraadvisor.repository;

import com.infraadvisor.domain.MetricPoint;
import com.infraadvisor.domain.MetricPointId;
import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface MetricPointRepository
        extends JpaRepository<MetricPoint, MetricPointId>, JpaSpecificationExecutor<MetricPoint> {

    List<MetricPoint> findByIdCollectTargetIdAndIdMetricIdAndTsBetweenOrderByTsAsc(
            Integer collectTargetId, Integer metricId, Instant fromTs, Instant toTs);
}
