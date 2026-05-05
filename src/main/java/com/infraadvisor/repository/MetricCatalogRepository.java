package com.infraadvisor.repository;

import com.infraadvisor.domain.MetricCatalog;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MetricCatalogRepository extends JpaRepository<MetricCatalog, Integer> {

    List<MetricCatalog> findByInfraTypeOrderByName(String infraType);

    List<MetricCatalog> findByHandlerTypeAndInfraTypeOrderByName(String handlerType, String infraType);

    List<MetricCatalog> findAllByOrderByIdAsc();

    @Query(
            """
            SELECT m FROM MetricCatalog m
            WHERE m.handlerType = :handlerType
              AND m.infraType <> :excludedInfraType
            ORDER BY m.name
            """)
    List<MetricCatalog> findByHandlerTypeAndInfraTypeNotOrderByName(
            @Param("handlerType") String handlerType, @Param("excludedInfraType") String excludedInfraType);
}
