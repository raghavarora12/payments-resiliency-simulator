package com.portfolio.paymentnetworkauthorizer.repository;

import com.portfolio.paymentnetworkauthorizer.model.OutboxEntity;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface OutboxRepository extends JpaRepository<OutboxEntity, Long> {

  List<OutboxEntity> findByPublishedFalseOrderByIdAsc();

  // A bulk update rather than load-mutate-save: no entity mutability needed, and Spring Data's
  // repository proxy (not the calling bean) is what makes @Transactional apply here, so there's
  // no self-invocation pitfall to work around (see OutboxPublisher's Javadoc for that pattern).
  @Modifying
  @Transactional
  @Query("UPDATE OutboxEntity o SET o.published = true WHERE o.id = :id")
  void markPublished(@Param("id") Long id);
}
