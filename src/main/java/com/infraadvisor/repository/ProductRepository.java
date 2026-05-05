package com.infraadvisor.repository;

import com.infraadvisor.domain.Application;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProductRepository extends JpaRepository<Application, Integer> {

    Optional<Application> findByCodeIgnoreCase(String code);
}
