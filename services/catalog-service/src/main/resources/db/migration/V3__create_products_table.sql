CREATE TABLE catalog.products (
    id UUID NOT NULL,
    category_id UUID NOT NULL,
    sku VARCHAR(64) NOT NULL,
    name VARCHAR(180) NOT NULL,
    slug VARCHAR(200) NOT NULL,
    description TEXT,
    price NUMERIC(19,4) NOT NULL,
    currency CHAR(3) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT pk_products PRIMARY KEY (id),
    CONSTRAINT uq_products_sku UNIQUE (sku),
    CONSTRAINT uq_products_slug UNIQUE (slug),
    CONSTRAINT fk_products_category FOREIGN KEY (category_id)
        REFERENCES catalog.categories (id) ON DELETE RESTRICT,
    CONSTRAINT ck_products_name_not_blank CHECK (btrim(name) <> ''),
    CONSTRAINT ck_products_sku_not_blank CHECK (btrim(sku) <> ''),
    CONSTRAINT ck_products_slug_not_blank CHECK (btrim(slug) <> ''),
    CONSTRAINT ck_products_price_nonnegative CHECK (price >= 0),
    CONSTRAINT ck_products_currency_format CHECK (currency COLLATE "C" ~ '^[A-Z]{3}$')
);

CREATE INDEX idx_products_category_id ON catalog.products (category_id);
