# ADR 0004: Inventory Pessimistic Row Locking

## Status

Accepted

## Context

Concurrent stock mutations could read the same quantities and overwrite each
other. Concurrent terminal transitions could apply one reservation's effects
twice. Inventory already owns the authoritative PostgreSQL data and uses local
Spring transactions; JVM locks would not protect multiple service instances.

## Decision

Use JPA `PESSIMISTIC_WRITE` queries for existing rows needed by mutation use cases.
Adjust and reserve lock the InventoryItem before reading quantities. Release and
commit consistently lock the reservation first, then its InventoryItem, before
changing either entity. No operation locks an existing reservation after taking
an item lock; reserve inserts a new reservation. Locks last until the local
transaction completes. Domain operations continue to enforce business rules.

Ordinary GET queries remain unlocked. Initialization cannot lock a nonexistent
item; UNIQUE(product_id) remains the final duplicate-row protection. No isolation
level change, optimistic version, retry, schema change, or additional index is
required. Existing primary/unique indexes support these lookups.

## Consequences

- Mutations serialize per InventoryItem; separate products use separate row locks.
- A competing terminal transition sees the completed reservation and is rejected
  using the existing invalid-state exception and HTTP 409 contract.
- Real PostgreSQL concurrent tests cover overselling, duplicate terminal effects,
  stock adjustments, and independent products. Tests confirm actual database lock
  contention before releasing competing workers.
- Contended rows wait, so transactions must remain short and contain no remote
  calls. Unexpected lock/database failures remain visible; no retry is added.
- This strategy favors correctness and simplicity for the current architecture;
  it is not a claim that pessimistic locking is universally optimal.
- Initialization error translation and distributed idempotency remain separate
  concerns; UNIQUE prevents duplicate initialization rows but no new handling of
  competing initialization responses is introduced here.
