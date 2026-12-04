-- NULL means an older plan has no provenance: fulfill it without modifying current Cart contents.
ALTER TABLE checkout.checkout_lines ADD COLUMN cart_item_revision UUID;
