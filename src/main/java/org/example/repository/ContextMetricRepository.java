package org.example.repository;

import org.example.domain.userprofile.ContextMetricEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ContextMetricRepository extends JpaRepository<ContextMetricEntity, Long> {
}
