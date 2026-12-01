package com.bpl.orderapp.admin.health;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ApplicationHealthConfigRepository extends JpaRepository<ApplicationHealthConfig, Long> {

    Optional<ApplicationHealthConfig> findByApplicationIdAndEnabledTrue(Long applicationId);

    boolean existsByApplicationIdAndEnabledTrue(Long applicationId);
}
