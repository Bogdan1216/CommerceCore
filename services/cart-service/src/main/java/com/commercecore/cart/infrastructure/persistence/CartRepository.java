package com.commercecore.cart.infrastructure.persistence;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CartRepository extends JpaRepository<Cart, UUID> {

    @Query("select distinct cart from Cart cart left join fetch cart.items where cart.id = :cartId")
    Optional<Cart> findWithItemsById(@Param("cartId") UUID cartId);
}
