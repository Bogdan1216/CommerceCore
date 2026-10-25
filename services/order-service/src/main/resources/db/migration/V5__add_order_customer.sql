-- Legacy rows have no trustworthy owner; fail migration rather than invent one.
ALTER TABLE orders.orders ADD COLUMN customer_id UUID NOT NULL;
