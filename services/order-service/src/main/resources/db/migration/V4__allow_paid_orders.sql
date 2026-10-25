ALTER TABLE orders.orders DROP CONSTRAINT ck_orders_status;
ALTER TABLE orders.orders ADD CONSTRAINT ck_orders_status CHECK (status IN ('CREATED', 'CANCELLED', 'PAID'));
