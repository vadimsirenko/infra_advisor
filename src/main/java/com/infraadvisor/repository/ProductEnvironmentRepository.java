package com.infraadvisor.repository;

import com.infraadvisor.domain.ProductEnvironment;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProductEnvironmentRepository extends JpaRepository<ProductEnvironment, Integer> {

    List<ProductEnvironment> findByApplicationIdAndContourTypeId(Integer applicationId, Integer contourTypeId);

    Optional<ProductEnvironment> findFirstByApplicationIdAndContourTypeId(
            Integer applicationId, Integer contourTypeId);

    List<ProductEnvironment> findByApplicationId(Integer applicationId);

    List<ProductEnvironment> findByContourTypeId(Integer contourTypeId);
}
