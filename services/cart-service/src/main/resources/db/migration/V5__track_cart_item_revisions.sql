ALTER TABLE cart.cart_items ADD COLUMN revision UUID;
UPDATE cart.cart_items SET revision = id;
ALTER TABLE cart.cart_items ALTER COLUMN revision SET NOT NULL;

-- Historical consumption identities remain replayable without inventing snapshot provenance.
ALTER TABLE cart.cart_consumption_lines ADD COLUMN revision UUID;
