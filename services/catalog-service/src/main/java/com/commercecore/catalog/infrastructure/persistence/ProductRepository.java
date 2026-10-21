package com.commercecore.catalog.infrastructure.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ProductRepository extends JpaRepository<Product, UUID> {

    Optional<Product> findBySku(String sku);

    Optional<Product> findBySlug(String slug);

    boolean existsBySku(String sku);

    boolean existsBySlug(String slug);

    List<Product> findAllByOrderByNameAscIdAsc();

    List<Product> findAllByCategoryIdOrderByNameAscIdAsc(UUID categoryId);
}
