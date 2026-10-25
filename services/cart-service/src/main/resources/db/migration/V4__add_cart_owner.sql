-- Legacy rows have no trustworthy owner; fail migration rather than invent one.
ALTER TABLE cart.carts ADD COLUMN owner_user_id UUID NOT NULL;
