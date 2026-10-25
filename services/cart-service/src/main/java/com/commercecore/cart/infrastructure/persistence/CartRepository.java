package com.commercecore.cart.infrastructure.persistence;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CartRepository extends JpaRepository<Cart, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select cart from Cart cart where cart.id = :cartId")
    Optional<Cart> findByIdForUpdate(@Param("cartId") UUID cartId);

    @Query("select distinct cart from Cart cart left join fetch cart.items where cart.id = :cartId")
    Optional<Cart> findWithItemsById(@Param("cartId") UUID cartId);
}
