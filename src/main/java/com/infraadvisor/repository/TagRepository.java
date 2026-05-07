package com.infraadvisor.repository;

import com.infraadvisor.domain.TagEntity;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TagRepository extends JpaRepository<TagEntity, Integer> {
    Optional<TagEntity> findByCodeIgnoreCase(String code);
}

