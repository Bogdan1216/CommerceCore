CREATE TABLE inventory.inventory_items (
    id UUID NOT NULL,
    product_id UUID NOT NULL,
    on_hand_quantity INTEGER NOT NULL DEFAULT 0,
    reserved_quantity INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT pk_inventory_items PRIMARY KEY (id),
    CONSTRAINT uq_inventory_items_product_id UNIQUE (product_id),
    CONSTRAINT ck_inventory_items_on_hand_non_negative CHECK (on_hand_quantity >= 0),
    CONSTRAINT ck_inventory_items_reserved_non_negative CHECK (reserved_quantity >= 0),
    CONSTRAINT ck_inventory_items_reserved_not_above_on_hand CHECK (reserved_quantity <= on_hand_quantity)
);
