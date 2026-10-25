-- Legacy rows have no trustworthy owner; fail migration rather than invent one.
ALTER TABLE checkout.checkout_sessions ADD COLUMN customer_id UUID NOT NULL;
