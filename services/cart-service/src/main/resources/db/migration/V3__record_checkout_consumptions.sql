CREATE TABLE cart.cart_consumptions (
    checkout_id UUID CONSTRAINT pk_cart_consumptions PRIMARY KEY,
    cart_id UUID NOT NULL REFERENCES cart.carts(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE cart.cart_consumption_lines (
    checkout_id UUID NOT NULL REFERENCES cart.cart_consumptions(checkout_id) ON DELETE CASCADE,
    product_id UUID NOT NULL,
    quantity INTEGER NOT NULL,
    CONSTRAINT pk_cart_consumption_lines PRIMARY KEY (checkout_id, product_id),
    CONSTRAINT ck_cart_consumption_quantity CHECK (quantity > 0)
);
