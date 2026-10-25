package com.commercecore.order.infrastructure.persistence;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OrderRepository extends JpaRepository<Order, UUID> {

    @Query("select distinct purchase from Order purchase left join fetch purchase.items where purchase.id = :orderId")
    Optional<Order> findWithItemsById(@Param("orderId") UUID orderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select purchase from Order purchase where purchase.id = :orderId")
    Optional<Order> findByIdForUpdate(@Param("orderId") UUID orderId);
}
