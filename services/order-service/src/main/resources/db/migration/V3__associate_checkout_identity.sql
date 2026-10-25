ALTER TABLE orders.orders
    ADD COLUMN checkout_id UUID,
    ADD CONSTRAINT uq_orders_checkout UNIQUE (checkout_id);
