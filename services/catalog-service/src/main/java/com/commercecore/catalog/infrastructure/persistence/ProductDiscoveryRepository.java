package com.commercecore.catalog.infrastructure.persistence;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.commercecore.catalog.application.DiscoveryProduct;
import com.commercecore.catalog.application.ShoppingConversation.Filters;
import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.Predicate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class ProductDiscoveryRepository {
    private final EntityManager entityManager;

    public ProductDiscoveryRepository(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Transactional(readOnly = true, timeout = 3)
    public List<DiscoveryProduct> search(Filters filters) {
        return query(filters, List.of());
    }

    @Transactional(readOnly = true, timeout = 3)
    public List<DiscoveryProduct> resolve(List<UUID> ids) {
        return ids.isEmpty() ? List.of() : query(null, ids);
    }

    private List<DiscoveryProduct> query(Filters filters, List<UUID> ids) {
        var builder = entityManager.getCriteriaBuilder();
        var query = builder.createQuery(DiscoveryProduct.class);
        var product = query.from(Product.class);
        var category = product.join("category");
        var text = builder.lower(builder.concat(builder.concat(builder.concat(product.get("name"), " "),
                builder.concat(category.get("name"), " ")),
                builder.concat(builder.coalesce(product.get("description"), ""), product.get("sku"))));
        List<Predicate> predicates = new ArrayList<>();
        if (filters != null) {
            for (var group : filters.terms()) {
                predicates.add(builder.or(group.stream().map(term -> builder.like(text, pattern(term), '\\'))
                        .toArray(Predicate[]::new)));
            }
            for (String excluded : filters.exclusions()) {
                predicates.add(builder.notLike(text, pattern(excluded), '\\'));
            }
            if (filters.currency() != null) predicates.add(builder.equal(product.get("currency"), filters.currency()));
            if (filters.minPrice() != null) predicates.add(builder.ge(product.get("price"), filters.minPrice()));
            if (filters.maxPrice() != null) predicates.add(builder.le(product.get("price"), filters.maxPrice()));
        } else {
            predicates.add(product.get("id").in(ids));
        }
        query.select(builder.construct(DiscoveryProduct.class, product.get("id"), category.get("id"),
                category.get("name"), product.get("sku"), product.get("name"), product.get("slug"),
                builder.substring(product.get("description"), 1, 1000), product.get("price"), product.get("currency")))
                .where(predicates.toArray(Predicate[]::new))
                .orderBy(builder.asc(product.get("currency")), builder.asc(product.get("price")), builder.asc(product.get("id")));
        return entityManager.createQuery(query).setMaxResults(4).setHint("jakarta.persistence.query.timeout", 2000)
                .getResultList();
    }

    private String pattern(String term) {
        return "%" + term.toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%")
                .replace("_", "\\_") + "%";
    }
}
