package com.portfolio.networkclearingprocessor.service;

import static org.mockito.Mockito.verify;

import com.portfolio.networkclearingprocessor.model.SettlementEntity;
import com.portfolio.networkclearingprocessor.model.SettlementStatus;
import com.portfolio.networkclearingprocessor.repository.SettlementRepository;
import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class SettlementPersistenceServiceTest {

  @Mock private SettlementRepository settlementRepository;

  private SettlementPersistenceService service;

  @BeforeEach
  void setUp() {
    service = new SettlementPersistenceService(settlementRepository);
  }

  @Test
  void savesTheSettlementRow() {
    SettlementEntity settlement =
        new SettlementEntity(
            "3fa85f64-5717-4562-b3fc-2c963f66afa6",
            "9c858901-8a57-4791-81fe-4c455b099bc9",
            "region-a",
            new BigDecimal("10.00"),
            SettlementStatus.CLEARED,
            null,
            Instant.now(),
            Instant.now());

    service.persist(settlement);

    verify(settlementRepository).save(settlement);
  }
}
