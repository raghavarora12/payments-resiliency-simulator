package com.portfolio.paymentnetworkauthorizer.repository;

import com.portfolio.paymentnetworkauthorizer.model.AuthorizationResultEntity;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AuthorizationResultRepository
    extends JpaRepository<AuthorizationResultEntity, Long> {

  Optional<AuthorizationResultEntity> findByRequestId(String requestId);
}
