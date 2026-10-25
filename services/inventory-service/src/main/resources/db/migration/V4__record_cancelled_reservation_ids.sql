-- A cancellation fence prevents a delayed create from reserving stock after compensation.
CREATE TABLE inventory.cancelled_reservation_ids (
    reservation_id UUID CONSTRAINT pk_cancelled_reservation_ids PRIMARY KEY,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
