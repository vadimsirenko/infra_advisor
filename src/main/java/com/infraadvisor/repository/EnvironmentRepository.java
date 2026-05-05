package com.infraadvisor.repository;

import com.infraadvisor.domain.ContourType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EnvironmentRepository extends JpaRepository<ContourType, Integer> {

    Optional<ContourType> findByCodeIgnoreCase(String code);
}
