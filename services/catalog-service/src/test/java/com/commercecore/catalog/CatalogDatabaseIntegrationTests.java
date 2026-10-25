package com.commercecore.catalog;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import com.commercecore.catalog.application.CategoryNotFoundException;
import com.commercecore.catalog.application.CreateCategoryCommand;
import com.commercecore.catalog.application.CreateCategoryService;
import com.commercecore.catalog.application.CreateProductCommand;
import com.commercecore.catalog.application.CreateProductService;
import com.commercecore.catalog.application.DeleteCategoryService;
import com.commercecore.catalog.application.DeleteProductService;
import com.commercecore.catalog.application.DuplicateCategorySlugException;
import com.commercecore.catalog.application.DuplicateProductSkuException;
import com.commercecore.catalog.application.DuplicateProductSlugException;
import com.commercecore.catalog.application.GetCategoryByIdService;
import com.commercecore.catalog.application.GetProductByIdService;
import com.commercecore.catalog.application.InvalidCategoryInputException;
import com.commercecore.catalog.application.InvalidProductInputException;
import com.commercecore.catalog.application.ListCategoriesService;
import com.commercecore.catalog.application.ListProductsService;
import com.commercecore.catalog.application.ProductNotFoundException;
import com.commercecore.catalog.application.UpdateCategoryCommand;
import com.commercecore.catalog.application.UpdateCategoryService;
import com.commercecore.catalog.application.UpdateProductCommand;
import com.commercecore.catalog.application.UpdateProductService;
import com.commercecore.catalog.infrastructure.persistence.Category;
import com.commercecore.catalog.infrastructure.persistence.CategoryRepository;
import com.commercecore.catalog.infrastructure.persistence.Product;
import com.commercecore.catalog.infrastructure.persistence.ProductRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class CatalogDatabaseIntegrationTests {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private final JdbcTemplate jdbcTemplate;
    private final EntityManager entityManager;
    private final CategoryRepository categoryRepository;
    private final ProductRepository productRepository;
    private final CreateProductService createProductService;
    private final CreateCategoryService createCategoryService;
    private final GetCategoryByIdService getCategoryByIdService;
    private final GetProductByIdService getProductByIdService;
    private final ListCategoriesService listCategoriesService;
    private final ListProductsService listProductsService;
    private final UpdateCategoryService updateCategoryService;
    private final UpdateProductService updateProductService;
    private final DeleteCategoryService deleteCategoryService;
    private final DeleteProductService deleteProductService;

    @Autowired
    CatalogDatabaseIntegrationTests(JdbcTemplate jdbcTemplate, EntityManager entityManager,
                                    CategoryRepository categoryRepository, ProductRepository productRepository,
                                    CreateCategoryService createCategoryService, CreateProductService createProductService,
                                    GetCategoryByIdService getCategoryByIdService, GetProductByIdService getProductByIdService,
                                    ListCategoriesService listCategoriesService, ListProductsService listProductsService,
                                    UpdateCategoryService updateCategoryService, UpdateProductService updateProductService,
                                    DeleteCategoryService deleteCategoryService, DeleteProductService deleteProductService) {
        this.jdbcTemplate = jdbcTemplate;
        this.entityManager = entityManager;
        this.categoryRepository = categoryRepository;
        this.productRepository = productRepository;
        this.createProductService = createProductService;
        this.createCategoryService = createCategoryService;
        this.getCategoryByIdService = getCategoryByIdService;
        this.getProductByIdService = getProductByIdService;
        this.listCategoriesService = listCategoriesService;
        this.listProductsService = listProductsService;
        this.updateCategoryService = updateCategoryService;
        this.updateProductService = updateProductService;
        this.deleteCategoryService = deleteCategoryService;
        this.deleteProductService = deleteProductService;
    }

    @Test
    void shouldConnectToPostgresAndApplyInitialCatalogMigration() {
        assertThat(jdbcTemplate.queryForObject("SELECT version()", String.class))
                .startsWith("PostgreSQL ");

        assertThat(jdbcTemplate.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM information_schema.schemata WHERE schema_name = 'catalog'
                )
                """, Boolean.class)).isTrue();

        assertThat(jdbcTemplate.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM information_schema.tables
                    WHERE table_schema = 'public' AND table_name = 'flyway_schema_history'
                )
                """, Boolean.class)).isTrue();

        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM public.flyway_schema_history
                WHERE version = '1' AND success = true
                """, Long.class)).isEqualTo(1L);
    }

    @Test
    void shouldCreateCategoriesTableAndRecordSuccessfulMigration() {
        assertThat(jdbcTemplate.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM information_schema.tables
                    WHERE table_schema = 'catalog' AND table_name = 'categories'
                )
                """, Boolean.class)).isTrue();

        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM public.flyway_schema_history
                WHERE version = '2' AND success = true
                """, Long.class)).isEqualTo(1L);
    }

    @Test
    void shouldCreateProductsTableAndRecordSuccessfulMigration() {
        assertThat(jdbcTemplate.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM information_schema.tables
                    WHERE table_schema = 'catalog' AND table_name = 'products'
                )
                """, Boolean.class)).isTrue();
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM public.flyway_schema_history
                WHERE version = '3' AND success = true
                """, Long.class)).isEqualTo(1L);
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM pg_constraint
                WHERE conrelid = 'catalog.products'::regclass
                  AND conname = 'fk_products_category' AND contype = 'f'
                  AND confrelid = 'catalog.categories'::regclass AND confdeltype = 'r'
                """, Long.class)).isEqualTo(1L);
    }

    @ParameterizedTest
    @CsvSource({
            "SKU-1, other-product, 10.0000, USD, uq_products_sku",
            "SKU-2, first-product, 10.0000, USD, uq_products_slug",
            "SKU-2, other-product, -0.0001, USD, ck_products_price_nonnegative",
            "SKU-2, other-product, 10.0000, usd, ck_products_currency_format"
    })
    @Transactional
    void shouldEnforceProductConstraints(String sku, String slug, BigDecimal price,
                                         String currency, String constraint) {
        UUID categoryId = UUID.randomUUID();
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        categoryRepository.saveAndFlush(new Category(categoryId, "Books", "product-books", timestamp, timestamp));
        insertProduct(categoryId, "SKU-1", "first-product", new BigDecimal("10.0000"), "USD");

        assertThatThrownBy(() -> insertProduct(categoryId, sku, slug, price, currency))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(constraint);
    }

    @Test
    @Transactional
    void shouldRejectProductWithUnknownCategory() {
        assertThatThrownBy(() -> insertProduct(UUID.randomUUID(), "SKU-1", "orphan-product", BigDecimal.ZERO, "USD"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("fk_products_category");
    }

    @Test
    @Transactional
    void shouldRestrictDeletionOfCategoryContainingProduct() {
        UUID categoryId = UUID.randomUUID();
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        categoryRepository.saveAndFlush(new Category(categoryId, "Books", "restricted-books", timestamp, timestamp));
        insertProduct(categoryId, "SKU-1", "first-product", BigDecimal.ZERO, "USD");

        assertThatThrownBy(() -> jdbcTemplate.update("DELETE FROM catalog.categories WHERE id = ?", categoryId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("fk_products_category");
    }

    private void insertProduct(UUID categoryId, String sku, String slug, BigDecimal price, String currency) {
        jdbcTemplate.update("""
                INSERT INTO catalog.products (id, category_id, sku, name, slug, price, currency)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), categoryId, sku, "Test product", slug, price, currency);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "A detailed product description")
    @Transactional
    void shouldPersistAndReloadProductUsingFlywaySchema(String description) {
        UUID categoryId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        Instant createdAt = Instant.parse("2026-01-01T10:00:00.123456Z");
        Instant updatedAt = Instant.parse("2026-01-02T11:00:00.654321Z");
        Category category = new Category(categoryId, "Books", "mapped-books", createdAt, updatedAt);
        entityManager.persist(category);
        Product product = new Product(productId, category, "BOOK-001", "Java Book", "java-book", description,
                new BigDecimal("29.90"), "USD", createdAt, updatedAt);

        entityManager.persist(product);
        entityManager.flush();
        entityManager.clear();

        Product reloaded = entityManager.find(Product.class, productId);
        assertThat(reloaded).isNotNull();
        assertThat(reloaded.getId()).isEqualTo(productId);
        assertThat(entityManager.getEntityManagerFactory().getPersistenceUnitUtil()
                .isLoaded(reloaded, "category")).isFalse();
        assertThat(reloaded.getCategory().getId()).isEqualTo(categoryId);
        assertThat(reloaded.getCategory().getName()).isEqualTo("Books");
        assertThat(jdbcTemplate.queryForObject("SELECT category_id FROM catalog.products WHERE id = ?",
                UUID.class, productId)).isEqualTo(categoryId);
        assertThat(reloaded.getSku()).isEqualTo("BOOK-001");
        assertThat(reloaded.getName()).isEqualTo("Java Book");
        assertThat(reloaded.getSlug()).isEqualTo("java-book");
        assertThat(reloaded.getDescription()).isEqualTo(description);
        assertThat(reloaded.getPrice()).isEqualTo(new BigDecimal("29.9000"));
        assertThat(reloaded.getCurrency()).isEqualTo("USD");
        assertThat(reloaded.getCreatedAt()).isEqualTo(createdAt);
        assertThat(reloaded.getUpdatedAt()).isEqualTo(updatedAt);
    }

    @Test
    void shouldCreateAndCommitProductWithoutNormalizingInput() {
        Category category = persistProductCategory("create-product-books");
        try {
            Instant before = Instant.now();
            Product created = createProductService.create(new CreateProductCommand(category.getId(), " Book-SKU ",
                    " Java Book ", " Java-Book ", " A description ", new BigDecimal("29.9000"), "USD"));

            assertThat(created.getId()).isNotNull();
            assertThat(created.getCategory().getId()).isEqualTo(category.getId());
            assertThat(created.getSku()).isEqualTo(" Book-SKU ");
            assertThat(created.getName()).isEqualTo(" Java Book ");
            assertThat(created.getSlug()).isEqualTo(" Java-Book ");
            assertThat(created.getDescription()).isEqualTo(" A description ");
            assertThat(created.getPrice()).isEqualTo(new BigDecimal("29.9000"));
            assertThat(created.getCurrency()).isEqualTo("USD");
            assertThat(created.getCreatedAt()).isBetween(before, Instant.now());
            assertThat(created.getUpdatedAt()).isEqualTo(created.getCreatedAt());

            Product persisted = productRepository.findById(created.getId()).orElseThrow();
            assertThat(persisted.getCategory().getId()).isEqualTo(category.getId());
            assertThat(persisted.getSku()).isEqualTo(created.getSku());
            assertThat(persisted.getName()).isEqualTo(created.getName());
            assertThat(persisted.getSlug()).isEqualTo(created.getSlug());
            assertThat(persisted.getDescription()).isEqualTo(created.getDescription());
            assertThat(persisted.getPrice()).isEqualTo(created.getPrice());
            assertThat(persisted.getCurrency()).isEqualTo("USD");
            assertThat(persisted.getCreatedAt()).isNotNull();
            assertThat(persisted.getUpdatedAt()).isNotNull();
        } finally {
            jdbcTemplate.update("DELETE FROM catalog.products WHERE category_id = ?", category.getId());
            categoryRepository.deleteById(category.getId());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"RON", "EUR", "USD"})
    @Transactional
    void shouldCreateProductWithNullDescriptionAndZeroPrice(String currency) {
        Category category = persistProductCategory("free-product-books");

        Product created = createProductService.create(new CreateProductCommand(category.getId(), "FREE-BOOK",
                "Free Book", "free-book", null, BigDecimal.ZERO, currency));
        entityManager.clear();

        Product persisted = productRepository.findById(created.getId()).orElseThrow();
        assertThat(persisted.getDescription()).isNull();
        assertThat(persisted.getPrice()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(persisted.getCurrency()).isEqualTo(currency);
    }

    @Test
    void shouldRejectProductCreationForUnknownCategoryWithoutCreatingRow() {
        UUID categoryId = UUID.randomUUID();
        long countBefore = productRepository.count();

        assertThatThrownBy(() -> createProductService.create(new CreateProductCommand(categoryId, "BOOK", "Book",
                "book", null, BigDecimal.TEN, "USD")))
                .isInstanceOf(CategoryNotFoundException.class).hasMessageContaining(categoryId.toString());
        assertThat(productRepository.count()).isEqualTo(countBefore);
    }

    @ParameterizedTest
    @MethodSource("invalidProductCommands")
    void shouldRejectInvalidProductInputWithoutCreatingRow(CreateProductCommand command) {
        long countBefore = productRepository.count();

        assertThatThrownBy(() -> createProductService.create(command)).isInstanceOf(InvalidProductInputException.class);

        assertThat(productRepository.count()).isEqualTo(countBefore);
    }

    static Stream<CreateProductCommand> invalidProductCommands() {
        UUID id = UUID.randomUUID();
        return Stream.of(
                null,
                new CreateProductCommand(null, "SKU", "Book", "book", null, BigDecimal.TEN, "USD"),
                new CreateProductCommand(id, null, "Book", "book", null, BigDecimal.TEN, "USD"),
                new CreateProductCommand(id, " \t\n", "Book", "book", null, BigDecimal.TEN, "USD"),
                new CreateProductCommand(id, "s".repeat(65), "Book", "book", null, BigDecimal.TEN, "USD"),
                new CreateProductCommand(id, "SKU", null, "book", null, BigDecimal.TEN, "USD"),
                new CreateProductCommand(id, "SKU", " \t\n", "book", null, BigDecimal.TEN, "USD"),
                new CreateProductCommand(id, "SKU", "n".repeat(181), "book", null, BigDecimal.TEN, "USD"),
                new CreateProductCommand(id, "SKU", "Book", null, null, BigDecimal.TEN, "USD"),
                new CreateProductCommand(id, "SKU", "Book", " \t\n", null, BigDecimal.TEN, "USD"),
                new CreateProductCommand(id, "SKU", "Book", "s".repeat(201), null, BigDecimal.TEN, "USD"),
                new CreateProductCommand(id, "SKU", "Book", "book", null, null, "USD"),
                new CreateProductCommand(id, "SKU", "Book", "book", null, new BigDecimal("-0.0001"), "USD"),
                new CreateProductCommand(id, "SKU", "Book", "book", null, BigDecimal.TEN, null),
                new CreateProductCommand(id, "SKU", "Book", "book", null, BigDecimal.TEN, "usd"),
                new CreateProductCommand(id, "SKU", "Book", "book", null, BigDecimal.TEN, "US"),
                new CreateProductCommand(id, "SKU", "Book", "book", null, BigDecimal.TEN, "USDD"),
                new CreateProductCommand(id, "SKU", "Book", "book", null, BigDecimal.TEN, "U1D"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"sku", "slug"})
    void shouldRejectDuplicateProductIdentifierWithoutCreatingRow(String identifier) {
        Category category = persistProductCategory("duplicate-product-books");
        try {
            Product created = createProductService.create(new CreateProductCommand(category.getId(), "BOOK-SKU",
                    "Book", "book-slug", null, BigDecimal.TEN, "USD"));
            long countBefore = productRepository.count();
            CreateProductCommand duplicate = new CreateProductCommand(category.getId(),
                    identifier.equals("sku") ? "BOOK-SKU" : "OTHER-SKU", "Other Book",
                    identifier.equals("slug") ? "book-slug" : "other-slug", null, BigDecimal.TEN, "USD");

            assertThatThrownBy(() -> createProductService.create(duplicate))
                    .isInstanceOf(identifier.equals("sku")
                            ? DuplicateProductSkuException.class : DuplicateProductSlugException.class);

            assertThat(productRepository.count()).isEqualTo(countBefore);
            assertThat(productRepository.findBySku("BOOK-SKU").orElseThrow().getId()).isEqualTo(created.getId());
            assertThat(productRepository.findBySlug("book-slug").orElseThrow().getId()).isEqualTo(created.getId());
        } finally {
            jdbcTemplate.update("DELETE FROM catalog.products WHERE category_id = ?", category.getId());
            categoryRepository.deleteById(category.getId());
        }
    }

    private Category persistProductCategory(String slug) {
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        return categoryRepository.saveAndFlush(new Category(UUID.randomUUID(), "Books", slug, timestamp, timestamp));
    }

    @Test
    void shouldRetrieveExistingProductWithoutChangingPersistedState() {
        Category category = persistProductCategory("get-product-books");
        UUID id = UUID.randomUUID();
        Instant createdAt = Instant.parse("2026-01-01T10:00:00Z");
        Instant updatedAt = Instant.parse("2026-01-02T11:00:00Z");
        try {
            productRepository.saveAndFlush(new Product(id, category, "GET-BOOK", "Java Book", "get-java-book",
                    "A Java guide", new BigDecimal("29.9000"), "USD", createdAt, updatedAt));
            var stateBefore = jdbcTemplate.queryForMap("SELECT * FROM catalog.products WHERE id = ?", id);

            Product product = getProductByIdService.get(id);

            assertThat(product.getId()).isEqualTo(id);
            assertThat(product.getCategory().getId()).isEqualTo(category.getId());
            assertThat(product.getSku()).isEqualTo("GET-BOOK");
            assertThat(product.getName()).isEqualTo("Java Book");
            assertThat(product.getSlug()).isEqualTo("get-java-book");
            assertThat(product.getDescription()).isEqualTo("A Java guide");
            assertThat(product.getPrice()).isEqualTo(new BigDecimal("29.9000"));
            assertThat(product.getCurrency()).isEqualTo("USD");
            assertThat(product.getCreatedAt()).isEqualTo(createdAt);
            assertThat(product.getUpdatedAt()).isEqualTo(updatedAt);
            assertThat(jdbcTemplate.queryForMap("SELECT * FROM catalog.products WHERE id = ?", id))
                    .isEqualTo(stateBefore);
        } finally {
            productRepository.deleteById(id);
            categoryRepository.deleteById(category.getId());
        }
    }

    @Test
    void shouldRejectUnknownProductIdWithNotFoundException() {
        UUID id = UUID.randomUUID();

        assertThatThrownBy(() -> getProductByIdService.get(id))
                .isInstanceOf(ProductNotFoundException.class)
                .hasMessageContaining(id.toString());
    }

    @Test
    void shouldUpdateAndCommitProductIncludingCategoryWithoutChangingIdentity() {
        Category originalCategory = persistProductCategory("update-original-category");
        Category nextCategory = persistProductCategory("update-next-category");
        Product original = persistProductForUpdate(originalCategory, "UPDATE-SKU", "update-slug");
        try {
            Instant before = Instant.now();
            Product updated = updateProductService.update(new UpdateProductCommand(original.getId(), nextCategory.getId(),
                    " New-SKU ", " New Book ", " New-Slug ", " New description ", new BigDecimal("19.5000"), "EUR"));

            assertThat(updated.getId()).isEqualTo(original.getId());
            assertThat(updated.getCategory().getId()).isEqualTo(nextCategory.getId());
            assertThat(updated.getSku()).isEqualTo(" New-SKU ");
            assertThat(updated.getName()).isEqualTo(" New Book ");
            assertThat(updated.getSlug()).isEqualTo(" New-Slug ");
            assertThat(updated.getDescription()).isEqualTo(" New description ");
            assertThat(updated.getPrice()).isEqualTo(new BigDecimal("19.5000"));
            assertThat(updated.getCurrency()).isEqualTo("EUR");
            assertThat(updated.getCreatedAt()).isEqualTo(original.getCreatedAt());
            assertThat(updated.getUpdatedAt()).isBetween(before, Instant.now()).isAfter(original.getUpdatedAt());

            Product persisted = productRepository.findById(original.getId()).orElseThrow();
            assertThat(persisted.getCategory().getId()).isEqualTo(nextCategory.getId());
            assertThat(persisted.getSku()).isEqualTo(updated.getSku());
            assertThat(persisted.getName()).isEqualTo(updated.getName());
            assertThat(persisted.getSlug()).isEqualTo(updated.getSlug());
            assertThat(persisted.getDescription()).isEqualTo(updated.getDescription());
            assertThat(persisted.getPrice()).isEqualTo(updated.getPrice());
            assertThat(persisted.getCurrency()).isEqualTo(updated.getCurrency());
            assertThat(persisted.getCreatedAt()).isEqualTo(original.getCreatedAt());
            assertThat(persisted.getUpdatedAt()).isBetween(
                    updated.getUpdatedAt().minusNanos(1_000), updated.getUpdatedAt().plusNanos(1_000));
        } finally {
            productRepository.deleteById(original.getId());
            categoryRepository.deleteAllById(List.of(originalCategory.getId(), nextCategory.getId()));
        }
    }

    @Test
    void shouldRejectUpdateOfUnknownProduct() {
        UUID id = UUID.randomUUID();
        assertThatThrownBy(() -> updateProductService.update(new UpdateProductCommand(id, UUID.randomUUID(),
                "SKU", "Book", "book", null, BigDecimal.TEN, "USD")))
                .isInstanceOf(ProductNotFoundException.class).hasMessageContaining(id.toString());
    }

    @Test
    void shouldRejectUnknownUpdateCategoryWithoutChangingProduct() {
        Category category = persistProductCategory("update-missing-category");
        Product original = persistProductForUpdate(category, "UPDATE-SKU", "update-slug");
        try {
            var stateBefore = jdbcTemplate.queryForMap("SELECT * FROM catalog.products WHERE id = ?", original.getId());
            UUID unknownCategory = UUID.randomUUID();

            assertThatThrownBy(() -> updateProductService.update(new UpdateProductCommand(original.getId(), unknownCategory,
                    "NEW-SKU", "New Book", "new-slug", null, BigDecimal.ZERO, "RON")))
                    .isInstanceOf(CategoryNotFoundException.class).hasMessageContaining(unknownCategory.toString());

            assertThat(jdbcTemplate.queryForMap("SELECT * FROM catalog.products WHERE id = ?", original.getId()))
                    .isEqualTo(stateBefore);
        } finally {
            productRepository.deleteById(original.getId());
            categoryRepository.deleteById(category.getId());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"sku", "slug"})
    void shouldAllowKeepingOwnProductIdentifierAndClearingDescription(String identifier) {
        Category category = persistProductCategory("update-own-identifier");
        Product original = persistProductForUpdate(category, "UPDATE-SKU", "update-slug");
        try {
            Product updated = updateProductService.update(new UpdateProductCommand(original.getId(), category.getId(),
                    identifier.equals("sku") ? original.getSku() : "NEW-SKU", "New Book",
                    identifier.equals("slug") ? original.getSlug() : "new-slug", null, BigDecimal.ZERO, "RON"));

            Product persisted = productRepository.findById(updated.getId()).orElseThrow();
            assertThat(persisted.getSku()).isEqualTo(updated.getSku());
            assertThat(persisted.getSlug()).isEqualTo(updated.getSlug());
            assertThat(persisted.getDescription()).isNull();
            assertThat(persisted.getPrice()).isEqualByComparingTo(BigDecimal.ZERO);
        } finally {
            productRepository.deleteById(original.getId());
            categoryRepository.deleteById(category.getId());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"sku", "slug"})
    void shouldRejectUpdateToAnotherProductsIdentifierWithoutChangingOriginal(String identifier) {
        Category category = persistProductCategory("update-duplicate-identifier");
        Product original = persistProductForUpdate(category, "ORIGINAL-SKU", "original-slug");
        Product other = persistProductForUpdate(category, "TAKEN-SKU", "taken-slug");
        try {
            var stateBefore = jdbcTemplate.queryForMap("SELECT * FROM catalog.products WHERE id = ?", original.getId());

            assertThatThrownBy(() -> updateProductService.update(new UpdateProductCommand(original.getId(), category.getId(),
                    identifier.equals("sku") ? other.getSku() : "NEW-SKU", "Changed Book",
                    identifier.equals("slug") ? other.getSlug() : "new-slug", null, BigDecimal.ZERO, "RON")))
                    .isInstanceOf(identifier.equals("sku")
                            ? DuplicateProductSkuException.class : DuplicateProductSlugException.class);

            assertThat(jdbcTemplate.queryForMap("SELECT * FROM catalog.products WHERE id = ?", original.getId()))
                    .isEqualTo(stateBefore);
        } finally {
            productRepository.deleteAllById(List.of(original.getId(), other.getId()));
            categoryRepository.deleteById(category.getId());
        }
    }

    @ParameterizedTest
    @MethodSource("invalidUpdateProductCommands")
    void shouldRejectInvalidProductUpdateWithoutChangingPersistedState(UpdateProductCommand command) {
        Category category = persistProductCategory("invalid-update-product-category");
        try {
            UUID id = UUID.fromString("00000000-0000-0000-0000-000000000020");
            Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
            productRepository.saveAndFlush(new Product(id, category, "ORIGINAL", "Book", "original", "Description",
                    BigDecimal.TEN, "USD", timestamp, timestamp));
            try {
                var stateBefore = jdbcTemplate.queryForMap("SELECT * FROM catalog.products WHERE id = ?", id);

                assertThatThrownBy(() -> updateProductService.update(command)).isInstanceOf(InvalidProductInputException.class);

                assertThat(jdbcTemplate.queryForMap("SELECT * FROM catalog.products WHERE id = ?", id)).isEqualTo(stateBefore);
            } finally {
                productRepository.deleteById(id);
            }
        } finally {
            categoryRepository.deleteById(category.getId());
        }
    }

    static Stream<UpdateProductCommand> invalidUpdateProductCommands() {
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000020");
        return Stream.concat(
                Stream.of(new UpdateProductCommand(null, UUID.randomUUID(), "SKU", "Book", "book", null,
                        BigDecimal.TEN, "USD")),
                invalidProductCommands().map(command -> command == null ? null : new UpdateProductCommand(id,
                        command.categoryId(), command.sku(), command.name(), command.slug(), command.description(),
                        command.price(), command.currency())));
    }

    private Product persistProductForUpdate(Category category, String sku, String slug) {
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        return productRepository.saveAndFlush(new Product(UUID.randomUUID(), category, sku, "Book", slug,
                "Description", new BigDecimal("29.9000"), "USD", timestamp, timestamp));
    }

    @Test
    @Transactional
    void shouldReturnEmptyProductListForEmptyCatalog() {
        assertThat(listProductsService.list(null, 0, 20).getContent()).isEmpty();
    }

    @Test
    @Transactional
    void shouldReturnEmptyProductListForCategoryWithoutProducts() {
        Category category = persistProductCategory("empty-product-category");

        assertThat(listProductsService.list(category.getId(), 0, 20).getContent()).isEmpty();
    }

    @Test
    @Transactional
    void shouldReturnEmptyProductListForUnknownCategory() {
        assertThat(listProductsService.list(UUID.randomUUID(), 0, 20).getContent()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"all", "category"})
    @Transactional
    void shouldListProductsInNameThenIdOrderWithOptionalCategoryFilter(String scope) {
        Category books = persistProductCategory("list-product-books");
        Category music = persistProductCategory("list-product-music");
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        UUID guideId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID firstBookId = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID secondBookId = UUID.fromString("00000000-0000-0000-0000-000000000003");
        UUID albumId = UUID.fromString("00000000-0000-0000-0000-000000000004");
        productRepository.saveAllAndFlush(List.of(
                new Product(guideId, books, "GUIDE-1", "Guide", "guide", null,
                        BigDecimal.TEN, "USD", timestamp, timestamp),
                new Product(secondBookId, books, "BOOK-2", "Book", "book-two", null,
                        BigDecimal.TEN, "USD", timestamp, timestamp),
                new Product(firstBookId, books, "BOOK-1", "Book", "book-one", null,
                        BigDecimal.TEN, "USD", timestamp, timestamp),
                new Product(albumId, music, "ALBUM-1", "Album", "album", null,
                        BigDecimal.TEN, "USD", timestamp, timestamp)));
        entityManager.clear();

        List<Product> products = listProductsService.list(scope.equals("all") ? null : books.getId(), 0, 20).getContent();

        if (scope.equals("all")) {
            assertThat(products).extracting(Product::getId)
                    .containsExactly(albumId, firstBookId, secondBookId, guideId);
        } else {
            assertThat(products).extracting(Product::getId).containsExactly(firstBookId, secondBookId, guideId);
            assertThat(products).allSatisfy(product ->
                    assertThat(product.getCategory().getId()).isEqualTo(books.getId()));
        }
    }

    @Test
    @Transactional
    void shouldSaveProductAndFindByIdSkuAndSlug() {
        UUID id = UUID.randomUUID();
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        Category category = new Category(UUID.randomUUID(), "Books", "repository-books", timestamp, timestamp);
        entityManager.persist(category);
        productRepository.saveAndFlush(new Product(id, category, "BOOK-001", "Java Book", "java-book",
                "A Java guide", new BigDecimal("29.9000"), "USD", timestamp, timestamp));
        entityManager.clear();

        Product byId = productRepository.findById(id).orElseThrow();
        assertThat(byId.getId()).isEqualTo(id);
        assertThat(byId.getCategory().getId()).isEqualTo(category.getId());
        assertThat(byId.getCategory().getName()).isEqualTo("Books");
        assertThat(byId.getSku()).isEqualTo("BOOK-001");
        assertThat(byId.getName()).isEqualTo("Java Book");
        assertThat(byId.getSlug()).isEqualTo("java-book");
        assertThat(byId.getDescription()).isEqualTo("A Java guide");
        assertThat(byId.getPrice()).isEqualTo(new BigDecimal("29.9000"));
        assertThat(byId.getCurrency()).isEqualTo("USD");
        assertThat(byId.getCreatedAt()).isEqualTo(timestamp);
        assertThat(byId.getUpdatedAt()).isEqualTo(timestamp);

        entityManager.clear();
        assertThat(productRepository.findBySku("BOOK-001").orElseThrow().getId()).isEqualTo(id);
        entityManager.clear();
        assertThat(productRepository.findBySlug("java-book").orElseThrow().getId()).isEqualTo(id);
        assertThat(productRepository.existsBySku("BOOK-001")).isTrue();
        assertThat(productRepository.existsBySlug("java-book")).isTrue();
    }

    @Test
    @Transactional
    void shouldReturnAbsenceForMissingProductSkuAndSlug() {
        assertThat(productRepository.findBySku("missing-sku")).isEmpty();
        assertThat(productRepository.findBySlug("missing-slug")).isEmpty();
        assertThat(productRepository.existsBySku("missing-sku")).isFalse();
        assertThat(productRepository.existsBySlug("missing-slug")).isFalse();
    }

    @Test
    @Transactional
    void shouldFindOnlyCategoryProductsOrderedByNameThenId() {
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        Category books = new Category(UUID.randomUUID(), "Books", "lookup-books", timestamp, timestamp);
        Category music = new Category(UUID.randomUUID(), "Music", "lookup-music", timestamp, timestamp);
        entityManager.persist(books);
        entityManager.persist(music);
        UUID cameraId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID firstBookId = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID secondBookId = UUID.fromString("00000000-0000-0000-0000-000000000003");
        productRepository.saveAllAndFlush(List.of(
                new Product(cameraId, books, "CAM-1", "Camera Guide", "camera-guide", null,
                        BigDecimal.TEN, "USD", timestamp, timestamp),
                new Product(secondBookId, books, "BOOK-2", "Book", "book-two", null,
                        BigDecimal.TEN, "USD", timestamp, timestamp),
                new Product(firstBookId, books, "BOOK-1", "Book", "book-one", null,
                        BigDecimal.TEN, "USD", timestamp, timestamp),
                new Product(UUID.randomUUID(), music, "MUSIC-1", "Album", "album", null,
                        BigDecimal.TEN, "USD", timestamp, timestamp)));
        entityManager.clear();

        List<Product> products = productRepository.findAllByCategoryIdOrderByNameAscIdAsc(books.getId(), PageRequest.of(0, 20)).getContent();

        assertThat(products).extracting(Product::getId).containsExactly(firstBookId, secondBookId, cameraId);
        assertThat(products).extracting(Product::getName).containsExactly("Book", "Book", "Camera Guide");
        assertThat(products).allSatisfy(product ->
                assertThat(product.getCategory().getId()).isEqualTo(books.getId()));
    }

    @Test
    @Transactional
    void shouldPersistAndReloadCategoryUsingFlywaySchema() {
        UUID id = UUID.randomUUID();
        Instant createdAt = Instant.parse("2026-01-01T10:00:00.123456Z");
        Instant updatedAt = Instant.parse("2026-01-02T11:00:00.654321Z");
        Category category = new Category(id, "Books", "Books-Unchanged", createdAt, updatedAt);

        entityManager.persist(category);
        entityManager.flush();
        entityManager.clear();

        Category reloaded = entityManager.find(Category.class, id);

        assertThat(reloaded).isNotNull();
        assertThat(reloaded.getId()).isEqualTo(id);
        assertThat(reloaded.getName()).isEqualTo("Books");
        assertThat(reloaded.getSlug()).isEqualTo("Books-Unchanged");
        assertThat(reloaded.getCreatedAt()).isEqualTo(createdAt);
        assertThat(reloaded.getUpdatedAt()).isEqualTo(updatedAt);
    }

    @Test
    @Transactional
    void shouldSaveCategoryAndFindByIdAndSlug() {
        UUID id = UUID.randomUUID();
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        Category category = new Category(id, "Music", "Music-Unchanged", timestamp, timestamp);

        categoryRepository.saveAndFlush(category);
        entityManager.clear();

        Category byId = categoryRepository.findById(id).orElseThrow();
        assertThat(byId.getName()).isEqualTo("Music");
        assertThat(byId.getSlug()).isEqualTo("Music-Unchanged");

        entityManager.clear();

        Category bySlug = categoryRepository.findBySlug("Music-Unchanged").orElseThrow();
        assertThat(bySlug.getId()).isEqualTo(id);
        assertThat(bySlug.getName()).isEqualTo("Music");
        assertThat(bySlug.getSlug()).isEqualTo("Music-Unchanged");
    }

    @Test
    @Transactional
    void shouldReturnEmptyForMissingSlug() {
        assertThat(categoryRepository.findBySlug("missing-category")).isEmpty();
    }

    @Test
    void shouldCreateAndCommitCategoryWithoutNormalizingInput() {
        Instant before = Instant.now();
        Category created = createCategoryService.create(new CreateCategoryCommand(" Books ", " Books-Slug "));
        try {
            assertThat(created.getId()).isNotNull();
            assertThat(created.getCreatedAt()).isBetween(before, Instant.now());
            assertThat(created.getUpdatedAt()).isEqualTo(created.getCreatedAt());

            Category persisted = categoryRepository.findById(created.getId()).orElseThrow();
            assertThat(persisted.getName()).isEqualTo(" Books ");
            assertThat(persisted.getSlug()).isEqualTo(" Books-Slug ");
            assertThat(persisted.getCreatedAt()).isNotNull();
            assertThat(persisted.getUpdatedAt()).isNotNull();
        } finally {
            categoryRepository.deleteById(created.getId());
        }
    }

    @ParameterizedTest
    @MethodSource("invalidCategoryCommands")
    void shouldRejectInvalidCategoryInputWithoutPersisting(CreateCategoryCommand command) {
        long countBefore = categoryRepository.count();

        assertThatThrownBy(() -> createCategoryService.create(command))
                .isInstanceOf(InvalidCategoryInputException.class);

        assertThat(categoryRepository.count()).isEqualTo(countBefore);
    }

    static Stream<CreateCategoryCommand> invalidCategoryCommands() {
        return Stream.of(
                null,
                new CreateCategoryCommand(null, "books"),
                new CreateCategoryCommand("Books", null),
                new CreateCategoryCommand("", "books"),
                new CreateCategoryCommand(" \t\n", "books"),
                new CreateCategoryCommand("Books", ""),
                new CreateCategoryCommand("Books", " \t\n"),
                new CreateCategoryCommand("n".repeat(121), "books"),
                new CreateCategoryCommand("Books", "s".repeat(141)));
    }

    @Test
    @Transactional
    void shouldAcceptDatabaseCharacterLimitsWithoutChangingInput() {
        String name = "\uD83D\uDCDA".repeat(120);
        String slug = "s".repeat(140);

        Category created = createCategoryService.create(new CreateCategoryCommand(name, slug));

        entityManager.clear();
        Category persisted = categoryRepository.findById(created.getId()).orElseThrow();
        assertThat(persisted.getName()).isEqualTo(name);
        assertThat(persisted.getSlug()).isEqualTo(slug);
    }

    @Test
    void shouldRejectDuplicateSlugWithoutCreatingAnotherRow() {
        Category created = createCategoryService.create(new CreateCategoryCommand("Books", "duplicate-books"));
        try {
            long countBefore = categoryRepository.count();

            assertThatThrownBy(() -> createCategoryService.create(
                    new CreateCategoryCommand("Other books", "duplicate-books")))
                    .isInstanceOf(DuplicateCategorySlugException.class);

            assertThat(categoryRepository.count()).isEqualTo(countBefore);
            assertThat(categoryRepository.findBySlug("duplicate-books").orElseThrow().getId())
                    .isEqualTo(created.getId());
        } finally {
            categoryRepository.deleteById(created.getId());
        }
    }

    @Test
    void shouldRetrieveExistingCategoryById() {
        UUID id = UUID.randomUUID();
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        categoryRepository.saveAndFlush(new Category(id, "Cameras", "cameras", timestamp, timestamp));
        try {
            Category category = getCategoryByIdService.get(id);

            assertThat(category.getId()).isEqualTo(id);
            assertThat(category.getName()).isEqualTo("Cameras");
            assertThat(category.getSlug()).isEqualTo("cameras");
            assertThat(category.getCreatedAt()).isEqualTo(timestamp);
            assertThat(category.getUpdatedAt()).isEqualTo(timestamp);
        } finally {
            categoryRepository.deleteById(id);
        }
    }

    @Test
    void shouldRejectUnknownCategoryIdWithNotFoundException() {
        UUID categoryId = UUID.randomUUID();

        assertThatThrownBy(() -> getCategoryByIdService.get(categoryId))
                .isInstanceOf(CategoryNotFoundException.class)
                .hasMessageContaining(categoryId.toString());
    }

    @Test
    void shouldUpdateAndCommitCategoryWithoutChangingIdentityOrNormalizingInput() {
        UUID id = UUID.randomUUID();
        Instant originalTimestamp = Instant.parse("2026-01-01T10:00:00Z");
        categoryRepository.saveAndFlush(new Category(id, "Books", "update-books", originalTimestamp, originalTimestamp));
        try {
            Instant before = Instant.now();
            Category updated = updateCategoryService.update(
                    new UpdateCategoryCommand(id, " New Books ", " New-Books "));

            assertThat(updated.getId()).isEqualTo(id);
            assertThat(updated.getName()).isEqualTo(" New Books ");
            assertThat(updated.getSlug()).isEqualTo(" New-Books ");
            assertThat(updated.getCreatedAt()).isEqualTo(originalTimestamp);
            assertThat(updated.getUpdatedAt()).isBetween(before, Instant.now());
            assertThat(updated.getUpdatedAt()).isAfter(originalTimestamp);

            Category persisted = categoryRepository.findById(id).orElseThrow();
            assertThat(persisted.getName()).isEqualTo(updated.getName());
            assertThat(persisted.getSlug()).isEqualTo(updated.getSlug());
            assertThat(persisted.getCreatedAt()).isEqualTo(originalTimestamp);
            // PostgreSQL stores timestamps at microsecond precision.
            assertThat(persisted.getUpdatedAt()).isBetween(
                    updated.getUpdatedAt().minusNanos(1_000), updated.getUpdatedAt().plusNanos(1_000));
        } finally {
            categoryRepository.deleteById(id);
        }
    }

    @Test
    void shouldRejectUpdateForUnknownCategory() {
        UUID id = UUID.randomUUID();

        assertThatThrownBy(() -> updateCategoryService.update(new UpdateCategoryCommand(id, "Books", "books")))
                .isInstanceOf(CategoryNotFoundException.class)
                .hasMessageContaining(id.toString());
    }

    @ParameterizedTest
    @MethodSource("invalidUpdateCommands")
    void shouldRejectInvalidUpdateWithoutChangingPersistedCategory(UpdateCategoryCommand command) {
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000010");
        categoryRepository.saveAndFlush(new Category(id, "Books", "invalid-update-books", timestamp, timestamp));
        try {
            assertThatThrownBy(() -> updateCategoryService.update(command))
                    .isInstanceOf(InvalidCategoryInputException.class);

            Category persisted = categoryRepository.findById(id).orElseThrow();
            assertThat(persisted.getName()).isEqualTo("Books");
            assertThat(persisted.getSlug()).isEqualTo("invalid-update-books");
            assertThat(persisted.getUpdatedAt()).isEqualTo(timestamp);
        } finally {
            categoryRepository.deleteById(id);
        }
    }

    static Stream<UpdateCategoryCommand> invalidUpdateCommands() {
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000010");
        return Stream.of(
                null,
                new UpdateCategoryCommand(null, "Books", "books"),
                new UpdateCategoryCommand(id, null, "books"),
                new UpdateCategoryCommand(id, "Books", null),
                new UpdateCategoryCommand(id, " \t\n", "books"),
                new UpdateCategoryCommand(id, "Books", " \t\n"),
                new UpdateCategoryCommand(id, "n".repeat(121), "books"),
                new UpdateCategoryCommand(id, "Books", "s".repeat(141)));
    }

    @Test
    void shouldRejectUpdateToAnotherCategorySlugWithoutChangingOriginal() {
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        UUID id = UUID.randomUUID();
        UUID otherId = UUID.randomUUID();
        categoryRepository.saveAllAndFlush(List.of(
                new Category(id, "Books", "update-original", timestamp, timestamp),
                new Category(otherId, "Music", "update-taken", timestamp, timestamp)));
        try {
            assertThatThrownBy(() -> updateCategoryService.update(
                    new UpdateCategoryCommand(id, "Changed", "update-taken")))
                    .isInstanceOf(DuplicateCategorySlugException.class);

            Category persisted = categoryRepository.findById(id).orElseThrow();
            assertThat(persisted.getName()).isEqualTo("Books");
            assertThat(persisted.getSlug()).isEqualTo("update-original");
            assertThat(persisted.getUpdatedAt()).isEqualTo(timestamp);
            assertThat(categoryRepository.findBySlug("update-taken").orElseThrow().getId()).isEqualTo(otherId);
        } finally {
            categoryRepository.deleteAllById(List.of(id, otherId));
        }
    }

    @Test
    void shouldAllowUpdateKeepingCurrentSlug() {
        UUID id = UUID.randomUUID();
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        categoryRepository.saveAndFlush(new Category(id, "Books", "update-same-slug", timestamp, timestamp));
        try {
            Category updated = updateCategoryService.update(
                    new UpdateCategoryCommand(id, "Renamed Books", "update-same-slug"));

            assertThat(updated.getSlug()).isEqualTo("update-same-slug");
            assertThat(categoryRepository.findById(id).orElseThrow().getName()).isEqualTo("Renamed Books");
        } finally {
            categoryRepository.deleteById(id);
        }
    }

    @Test
    void shouldDeleteAndCommitProductWhilePreservingCategory() {
        Category category = persistProductCategory("delete-product-category");
        Product product = persistProductForUpdate(category, "DELETE-SKU", "delete-product");
        try {
            long countBefore = productRepository.count();

            deleteProductService.delete(product.getId());

            assertThat(productRepository.existsById(product.getId())).isFalse();
            assertThat(productRepository.findById(product.getId())).isEmpty();
            assertThat(productRepository.count()).isEqualTo(countBefore - 1);
            assertThat(categoryRepository.findById(category.getId())).isPresent();
        } finally {
            productRepository.deleteById(product.getId());
            categoryRepository.deleteById(category.getId());
        }
    }

    @Test
    void shouldRejectDeletionOfUnknownProduct() {
        UUID id = UUID.randomUUID();

        assertThatThrownBy(() -> deleteProductService.delete(id))
                .isInstanceOf(ProductNotFoundException.class)
                .hasMessageContaining(id.toString());
    }

    @Test
    void shouldRejectDeletionWithNullProductId() {
        assertThatThrownBy(() -> deleteProductService.delete(null))
                .isInstanceOf(InvalidProductInputException.class)
                .hasMessage("Product ID is required");
    }

    @Test
    void shouldDeleteOnlyRequestedProduct() {
        Category category = persistProductCategory("delete-isolated-product-category");
        Product deleted = persistProductForUpdate(category, "DELETE-SKU", "delete-product");
        Product retained = persistProductForUpdate(category, "RETAIN-SKU", "retain-product");
        try {
            var retainedState = jdbcTemplate.queryForMap("SELECT * FROM catalog.products WHERE id = ?", retained.getId());
            long countBefore = productRepository.count();

            deleteProductService.delete(deleted.getId());

            assertThat(productRepository.findById(deleted.getId())).isEmpty();
            assertThat(productRepository.findById(retained.getId())).isPresent();
            assertThat(productRepository.count()).isEqualTo(countBefore - 1);
            assertThat(jdbcTemplate.queryForMap("SELECT * FROM catalog.products WHERE id = ?", retained.getId()))
                    .isEqualTo(retainedState);
            assertThat(categoryRepository.findById(category.getId())).isPresent();
        } finally {
            productRepository.deleteAllById(List.of(deleted.getId(), retained.getId()));
            categoryRepository.deleteById(category.getId());
        }
    }

    @Test
    void shouldDeleteAndCommitExistingCategory() {
        UUID id = UUID.randomUUID();
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        categoryRepository.saveAndFlush(new Category(id, "Books", "delete-books", timestamp, timestamp));
        try {
            long countBefore = categoryRepository.count();

            deleteCategoryService.delete(id);

            assertThat(categoryRepository.existsById(id)).isFalse();
            assertThat(categoryRepository.findById(id)).isEmpty();
            assertThat(categoryRepository.count()).isEqualTo(countBefore - 1);
        } finally {
            categoryRepository.deleteById(id);
        }
    }

    @Test
    void shouldRejectDeletionOfUnknownCategory() {
        UUID id = UUID.randomUUID();

        assertThatThrownBy(() -> deleteCategoryService.delete(id))
                .isInstanceOf(CategoryNotFoundException.class)
                .hasMessageContaining(id.toString());
    }

    @Test
    void shouldDeleteOnlyRequestedCategory() {
        UUID deletedId = UUID.randomUUID();
        UUID retainedId = UUID.randomUUID();
        Instant createdAt = Instant.parse("2026-01-01T10:00:00Z");
        Instant updatedAt = Instant.parse("2026-01-02T10:00:00Z");
        categoryRepository.saveAllAndFlush(List.of(
                new Category(deletedId, "Books", "delete-isolated-books", createdAt, updatedAt),
                new Category(retainedId, "Music", "delete-retained-music", createdAt, updatedAt)));
        try {
            deleteCategoryService.delete(deletedId);

            assertThat(categoryRepository.findById(deletedId)).isEmpty();
            Category retained = categoryRepository.findById(retainedId).orElseThrow();
            assertThat(retained.getId()).isEqualTo(retainedId);
            assertThat(retained.getName()).isEqualTo("Music");
            assertThat(retained.getSlug()).isEqualTo("delete-retained-music");
            assertThat(retained.getCreatedAt()).isEqualTo(createdAt);
            assertThat(retained.getUpdatedAt()).isEqualTo(updatedAt);
        } finally {
            categoryRepository.deleteAllById(List.of(deletedId, retainedId));
        }
    }

    @Test
    @Transactional
    void shouldReturnEmptyListWhenNoCategoriesExist() {
        assertThat(listCategoriesService.list(0, 20).getContent()).isEmpty();
    }

    @Test
    @Transactional
    void shouldListAllCategoriesByNameThenIdAscending() {
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        UUID cameraId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID firstBookId = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID secondBookId = UUID.fromString("00000000-0000-0000-0000-000000000003");
        categoryRepository.saveAllAndFlush(List.of(
                new Category(cameraId, "Cameras", "list-cameras", timestamp, timestamp),
                new Category(secondBookId, "Books", "list-books-second", timestamp, timestamp),
                new Category(firstBookId, "Books", "list-books-first", timestamp, timestamp)));
        entityManager.clear();

        List<Category> categories = listCategoriesService.list(0, 20).getContent();

        assertThat(categories).extracting(Category::getId)
                .containsExactly(firstBookId, secondBookId, cameraId);
        assertThat(categories).extracting(Category::getName).containsExactly("Books", "Books", "Cameras");
    }
}
