package com.portfolio.networkclearingprocessor.repository;

import com.portfolio.networkclearingprocessor.model.SettlementEntity;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SettlementRepository extends JpaRepository<SettlementEntity, Long> {

  Optional<SettlementEntity> findByRequestId(String requestId);
}
